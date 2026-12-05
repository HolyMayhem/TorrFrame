package tv.torrframe.features.player

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.*

internal enum class RecoveryState { Idle, Reconnecting, Failed }

/** Runs on the player's application thread and owns retries for its current media item. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackRecovery(
    private val scope: CoroutineScope,
    private val hostVisible: () -> Boolean,
    private val canReconnect: suspend (MediaItem) -> Boolean,
    private val publish: (RecoveryState) -> Unit,
) {
    private var player: Player? = null
    private var item: MediaItem? = null
    private var attempts = 0
    private var position = 0L
    private var stalledSince: Long? = null
    private var healthySince: Long? = null
    private var job: Job? = null
    private var generation = 0L
    private var failed = false

    init {
        scope.launch {
            while (isActive) {
                tick()
                delay(1_000)
            }
        }
    }

    fun bind(player: Player) {
        cancelPending()
        this.player = player
        reset(player.currentMediaItem)
    }

    private fun reset(next: MediaItem?) {
        item = next
        position = 0
        attempts = 0
        stalledSince = null
        healthySince = null
        failed = false
        publish(RecoveryState.Idle)
    }

    private fun tick() {
        val source = player ?: return
        val current = source.currentMediaItem
        if (current != item) {
            cancelPending()
            reset(current)
        }
        if (!hostVisible() || current == null) {
            cancelPending()
            stalledSince = null
            return
        }
        if (!current.isNetworkStream || failed || job?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (source.playbackState == Player.STATE_READY && source.playerError == null) {
            position = source.currentPosition.coerceAtLeast(0)
            stalledSince = null
            if (source.isPlaying) {
                val since = healthySince ?: now.also { healthySince = it }
                if (now - since >= 60_000) attempts = 0
            } else healthySince = null
            return
        }
        healthySince = null
        if (source.playbackState == Player.STATE_BUFFERING) {
            position = source.currentPosition.coerceAtLeast(0)
            if (stalledSince == null) stalledSince = now
        } else stalledSince = null
        val error = source.playerError
        val recoverable = error != null && isRecoverable(error, source is VlcPlaybackPlayer)
        // LibVLC can surface a truncated HTTP stream as EOF instead of a network error.
        val earlyEof = source is VlcPlaybackPlayer && source.playbackState == Player.STATE_ENDED &&
            source.playWhenReady && source.duration > 0 && source.currentPosition in 1 until (source.duration - 5_000)
        if (recoverable || earlyEof || stalledSince?.let { now - it >= 35_000 } == true) reconnect(source, current)
    }

    fun retry(): Boolean {
        val source = player ?: return false
        val current = source.currentMediaItem ?: return false
        if (!hostVisible()) return false
        cancelPending()
        failed = false
        attempts = 0
        item = current
        position = source.currentPosition.takeIf { it > 0 } ?: position
        if (current.isNetworkStream) reconnect(source, current)
        else {
            publish(RecoveryState.Idle)
            source.prepare()
        }
        return true
    }

    fun cancel(): Boolean {
        if (job?.isActive != true) return false
        cancelPending()
        fail(player ?: return false)
        return true
    }

    private fun reconnect(source: Player, current: MediaItem) {
        position = source.currentPosition.takeIf { it > 0 } ?: position
        val tracks = source.trackSelectionParameters
        val attemptGeneration = ++generation
        publish(RecoveryState.Reconnecting)
        job = scope.launch {
            fun stillCurrent() = generation == attemptGeneration && player === source && source.currentMediaItem == current && hostVisible()
            try {
                while (stillCurrent() && attempts < DELAYS.size) {
                    delay(DELAYS[attempts++])
                    if (!stillCurrent()) return@launch
                    if (!canReconnect(current)) continue
                    if (!stillCurrent()) return@launch
                    val playWhenReady = source.playWhenReady
                    source.setMediaItem(current, position)
                    source.trackSelectionParameters = tracks
                    source.playWhenReady = playWhenReady
                    source.prepare()
                    val ready = withTimeoutOrNull(20_000) {
                        while (stillCurrent() && source.playerError == null && source.playbackState != Player.STATE_READY) delay(250)
                        stillCurrent() && source.playerError == null && source.playbackState == Player.STATE_READY
                    } == true
                    if (ready) return@launch
                }
                if (stillCurrent()) fail(source)
            } finally {
                if (generation == attemptGeneration) {
                    stalledSince = null
                    if (!failed) publish(RecoveryState.Idle)
                }
            }
        }
    }

    private fun fail(source: Player) {
        failed = true
        publish(RecoveryState.Failed)
        source.stop()
    }

    private fun cancelPending() {
        if (job?.isActive == true) {
            generation++
            job?.cancel()
            if (!failed) publish(RecoveryState.Idle)
        }
        job = null
    }

    private val MediaItem.isNetworkStream get() = localConfiguration?.uri?.scheme in setOf("http", "https")

    private companion object {
        val DELAYS = longArrayOf(800, 2_500, 6_000)
        fun isRecoverable(error: PlaybackException, fromVlc: Boolean): Boolean {
            val response = error.cause as? HttpDataSource.InvalidResponseCodeException
            if (response != null) return response.responseCode in setOf(404, 408, 429) || response.responseCode in 500..599
            return fromVlc || error.errorCode in setOf(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            )
        }
    }
}
