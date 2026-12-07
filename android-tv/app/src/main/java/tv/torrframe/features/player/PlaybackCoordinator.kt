package tv.torrframe.features.player

import android.content.Context
import android.content.Intent
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import tv.torrframe.R
import tv.torrframe.core.server.ApplicationActionFailure

data class PlaybackTrack(val id: String, val type: String, val label: String, val selected: Boolean)
data class PlaybackSnapshot(val active: Boolean = false, val identity: String = "", val title: String = "",
    val playing: Boolean = false, val buffering: Boolean = false, val position: Long = 0, val duration: Long = 0,
    val tracks: List<PlaybackTrack> = emptyList(), val error: Boolean = false,
    val playWhenReady: Boolean = false, val ended: Boolean = false, val seekable: Boolean = false,
    val stopping: Boolean = false)

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackCoordinator(private val context: Context, private val settings: () -> tv.torrframe.core.storage.Settings,
    private val visible: () -> Boolean) {
    private var player: Player? = null
    private var checkpoint: (() -> Unit)? = null
    private val mutable = MutableStateFlow(PlaybackSnapshot())
    val state = mutable.asStateFlow()
    private val mutableRecovery = MutableStateFlow(RecoveryState.Idle)
    internal val recovery = mutableRecovery.asStateFlow()
    internal fun recoveryChanged(state: RecoveryState) { mutableRecovery.value = state }
    private val host = MutableStateFlow<Any?>(null)
    val activeHost = host.asStateFlow()
    private val compatibility = MutableStateFlow<VlcPlaybackPlayer?>(null)
    internal val compatibilityPlayer = compatibility.asStateFlow()
    private var serviceStop: CompletableDeferred<Unit>? = null
    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var hostVisible = false
    val hasVisibleHost get() = host.value != null && hostVisible
    fun ownsHost(owner: Any) = host.value === owner
    fun claimHost(owner: Any) {
        pauseInternal()
        hostVisible = false
        host.value = owner
    }
    fun hostVisibility(owner: Any, visible: Boolean) { if (ownsHost(owner)) hostVisible = visible }
    fun stopHost(owner: Any) { if (ownsHost(owner)) stopInternal() }
    fun pauseInternal() { checkpoint?.invoke(); player?.pause(); refresh() }
    internal val observedReleases = ObservedReleaseMetadata()
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TRACKS_CHANGED)) observedReleases.observe(player)
            refresh()
        }
    }
    fun attach(player: Player, checkpoint: () -> Unit) {
        this.player?.takeIf { it !== player }?.let { previous ->
            this.checkpoint?.invoke(); previous.removeListener(listener); previous.pause(); previous.stop(); previous.clearMediaItems()
        }
        this.player = player; this.checkpoint = checkpoint
        compatibility.value = player as? VlcPlaybackPlayer
        player.addListener(listener); refresh()
    }
    fun detach(source: Player) {
        if (player !== source) return
        source.removeListener(listener); player = null; checkpoint = null
        compatibility.value = null
    }
    fun serviceStopped() {
        recoveryChanged(RecoveryState.Idle)
        mutable.value = PlaybackSnapshot()
        serviceStop?.complete(Unit)
        serviceStop = null
    }
    fun refresh() {
        val p = player ?: return
        if (serviceStop != null) return
        val tracks = p.playbackTracks()
        mutable.value = PlaybackSnapshot(p.currentMediaItem != null, p.currentMediaItem?.mediaId.orEmpty(),
            p.mediaMetadata.title?.toString().orEmpty(), p.isPlaying, p.playbackState == Player.STATE_BUFFERING,
            p.currentPosition.coerceAtLeast(0), p.duration.coerceAtLeast(0), tracks, p.playerError != null, p.playWhenReady, p.playbackState == Player.STATE_ENDED, p.isCurrentMediaItemSeekable)
    }
    suspend fun command(type: String, position: Long? = null, track: String? = null, identity: String? = null) = withContext(Dispatchers.Main.immediate) {
        val p = player ?: throw ApplicationActionFailure(R.string.phone_no_playback)
        if (identity != null && p.currentMediaItem?.mediaId != identity) throw ApplicationActionFailure(R.string.phone_playback_changed)
        when (type) {
            "play" -> { if (!hasVisibleHost) throw ApplicationActionFailure(R.string.phone_open_tv); if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() }
            "pause" -> p.pause()
            "stop" -> {
                stopInternal()
                serviceStop?.let { withTimeout(10_000) { it.await() } }
            }
            "seek" -> { require(p.isCurrentMediaItemSeekable && position != null && position >= 0); p.seekTo(position.coerceAtMost(p.duration.coerceAtLeast(0))) }
            "track" -> p.selectPlaybackTrack(track)
            else -> error("Unknown playback command")
        }
        refresh()
    }
    suspend fun open(stream: String, identity: String, title: String) = withContext(Dispatchers.Main.immediate) {
        serviceStop?.let { withTimeout(10_000) { it.await() } }
        if (!visible()) throw ApplicationActionFailure(R.string.phone_open_tv)
        launchActivity(stream, identity, title, settings().playerMode == PlayerMode.Internal)
    }
    internal fun openNextEpisode(stream: String, identity: String, title: String) {
        if (hasVisibleHost && serviceStop == null && visible()) launchActivity(stream, identity, title, internal = true)
    }
    private fun launchActivity(stream: String, identity: String, title: String, internal: Boolean) {
        val activity = if (internal) PlayerActivity::class.java else PlayerChoiceActivity::class.java
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or if (activity == PlayerActivity::class.java)
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP else 0
        context.startActivity(Intent(context, activity).addFlags(flags)
            .putExtra("stream", stream).putExtra("identity", identity).putExtra("title", title))
    }
    internal suspend fun stopForExit() = withContext(Dispatchers.Main.immediate) {
        stopInternal()
        serviceStop?.let { withTimeout(10_000) { it.await() } }
        Unit
    }

    fun stopInternal() {
        if (serviceStop != null) return
        val playback = player
        if (playback != null) {
            serviceStop = CompletableDeferred()
            mutable.value = mutable.value.copy(stopping = true)
        }
        hostVisible = false
        checkpoint?.invoke()
        playback?.pause()
        playback?.stop()
        lifecycleScope.launch {
            try {
                if (playback is VlcPlaybackPlayer) playback.awaitNativeStop()
                else playback?.clearMediaItems()
            } finally {
                host.value = null
                context.stopService(Intent(context, PlaybackService::class.java))
            }
        }
    }
}
