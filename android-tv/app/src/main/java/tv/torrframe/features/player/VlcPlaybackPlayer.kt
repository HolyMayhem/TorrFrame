package tv.torrframe.features.player

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CompletableDeferred
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer as VlcPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import tv.torrframe.core.storage.Settings

/** Adapts the VideoLAN engine to the same MediaSession and controls as ExoPlayer. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class VlcPlaybackPlayer(context: Context, private val settings: Settings, private val softwareOnly: Boolean,
    private val isHostVisible: () -> Boolean) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val libVlc = LibVLC(context)
    private val vlc = VlcPlayer(libVlc)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val nativeQueue = java.util.concurrent.Executors.newSingleThreadExecutor()
    val releaseComplete = CompletableDeferred<Unit>()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change -> if (change < 0 && wantsPlay) pause() }, Handler(Looper.getMainLooper()))
        .build()
    private var item: MediaItem? = null
    private var view: VLCVideoLayout? = null
    private var appliedAspect: VideoAspect? = null
    private var phase = STATE_IDLE
    private var error: PlaybackException? = null
    private var wantsPlay = false
    private var seekingTo: Long? = null
    private var position = 0L
    private var duration = C.TIME_UNSET
    private var seekable = false
    private var tracks = Tracks.EMPTY
    private var chosen = TrackSelectionParameters.DEFAULT
    private var speed = PlaybackParameters(settings.builtInPlayer.speed)
    private var size = VideoSize.UNKNOWN
    private var released = false
    private var videoRendered = false
    private var hasFocus = false
    private val commands = Player.Commands.Builder().addAll(
        COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_RELEASE,
        COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_DEFAULT_POSITION, COMMAND_SEEK_TO_MEDIA_ITEM,
        COMMAND_SEEK_BACK, COMMAND_SEEK_FORWARD, COMMAND_SET_SPEED_AND_PITCH,
        COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA,
        COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS, COMMAND_GET_TRACKS, COMMAND_SET_TRACK_SELECTION_PARAMETERS
    ).build()

    init { vlc.setEventListener(::onEvent) }

    fun attachView(target: VLCVideoLayout) {
        if (released || view === target) return
        view?.let(::detachView)
        vlc.attachViews(target, null, true, false)
        view = target
        appliedAspect = null
        if (phase == STATE_BUFFERING && !started) start()
    }

    fun detachView(target: VLCVideoLayout) {
        if (view !== target) return
        vlc.detachViews()
        view = null
    }

    fun setAspect(aspect: VideoAspect) {
        if (released || appliedAspect == aspect) return
        appliedAspect = aspect
        vlc.videoScale = when (aspect) {
            VideoAspect.Fit -> VlcPlayer.ScaleType.SURFACE_BEST_FIT
            VideoAspect.Zoom -> VlcPlayer.ScaleType.SURFACE_FIT_SCREEN
            VideoAspect.Fill -> VlcPlayer.ScaleType.SURFACE_FILL
        }
    }

    override fun getState(): State {
        val playlist = item?.let {
            listOf(MediaItemData.Builder(it.mediaId.ifBlank { it.localConfiguration?.uri.toString() })
                .setMediaItem(it).setTracks(tracks)
                .setDurationUs(duration.takeIf { ms -> ms > 0 }?.times(1000) ?: C.TIME_UNSET)
                .setIsSeekable(seekable).build())
        }.orEmpty()
        return State.Builder().setAvailableCommands(commands).setPlaylist(playlist)
            .setPlayWhenReady(wantsPlay, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(phase).setIsLoading(phase == STATE_BUFFERING)
            .setPlayerError(error).setVideoSize(size).setNewlyRenderedFirstFrame(videoRendered)
            .setTrackSelectionParameters(chosen).setPlaybackParameters(speed)
            .setContentPositionMs(PositionSupplier { seekingTo ?: position }).build()
            .also { videoRendered = false }
    }

    private var started = false
    private fun nativeAction(block: () -> Unit): SettableFuture<Void> = SettableFuture.create<Void>().also { result ->
        nativeQueue.execute {
            try { block(); result.set(null) }
            catch (e: Exception) { result.setException(e) }
        }
    }

    override fun handleSetMediaItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long): SettableFuture<Void> {
        started = false
        phase = STATE_IDLE
        error = null
        tracks = Tracks.EMPTY
        size = VideoSize.UNKNOWN
        duration = C.TIME_UNSET
        seekable = false
        item = items.getOrNull(startIndex.coerceAtLeast(0))
        position = startPositionMs.coerceAtLeast(0)
        seekingTo = startPositionMs.takeIf { ms -> ms > 0 }
        return nativeAction { vlc.stop() }
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int) = handleSetMediaItems(emptyList(), 0, 0)

    override fun handlePrepare() = Futures.immediateVoidFuture().also {
        if (item != null && (phase == STATE_IDLE || phase == STATE_ENDED)) {
            phase = STATE_BUFFERING
            error = null
            if (view != null) start()
        }
    }

    private fun start() {
        val current = item ?: return
        val uri = current.localConfiguration?.uri ?: return
        val offset = seekingTo
        val volume = if (wantsPlay && requestFocus()) 100 else 0
        started = true
        nativeAction {
            val media = Media(libVlc, uri)
            try {
                media.setHWDecoderEnabled(!softwareOnly, false)
                settings.audioLanguage.takeIf(String::isNotBlank)?.let { media.addOption(":audio-language=$it") }
                settings.subtitleLanguage.takeIf(String::isNotBlank)?.let { media.addOption(":sub-language=$it") }
                offset?.let { media.addOption(":start-time=${it / 1000.0}") }
                current.localConfiguration?.subtitleConfigurations?.forEach {
                    media.addSlave(IMedia.Slave(IMedia.Slave.Type.Subtitle, 4, it.uri.toString()))
                }
                vlc.media = media
            } finally { media.release() }
            vlc.volume = volume
            vlc.play()
        }
    }

    private fun requestFocus(): Boolean {
        if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }
    private fun abandonFocus() {
        if (hasFocus) audio.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean) = Futures.immediateVoidFuture().also {
        wantsPlay = playWhenReady && isHostVisible()
        if (wantsPlay && started) {
            wantsPlay = requestFocus()
            if (wantsPlay) nativeAction { vlc.volume = 100; vlc.play() }
        } else if (!wantsPlay) {
            if (started) nativeAction { if (vlc.isPlaying) vlc.pause() }
            abandonFocus()
        }
    }
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int) = Futures.immediateVoidFuture().also {
        val position = positionMs.coerceAtLeast(0)
        if (phase == STATE_ENDED) {
            started = false
            phase = STATE_BUFFERING
            seekingTo = position
            if (view != null) start()
        } else if (seekable) {
            seekingTo = position
            nativeAction { vlc.time = position }
        }
    }
    override fun handleSetPlaybackParameters(parameters: PlaybackParameters) = Futures.immediateVoidFuture().also {
        speed = parameters
        if (started) nativeAction { vlc.rate = parameters.speed }
    }

    override fun handleSetTrackSelectionParameters(parameters: TrackSelectionParameters) = Futures.immediateVoidFuture().also {
        chosen = parameters
        if (started) {
            applyChosenTracks()
            updateTracks()
        }
    }

    private fun applyChosenTracks() {
        val muteText = C.TRACK_TYPE_TEXT in chosen.disabledTrackTypes
        if (muteText) vlc.spuTrack = -1
        for (override in chosen.overrides.values) {
            val group = override.mediaTrackGroup
            val id = group.id.substringAfter(':').toIntOrNull() ?: continue
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> if (vlc.audioTracks.orEmpty().any { it.id == id }) vlc.audioTrack = id
                C.TRACK_TYPE_TEXT -> if (!muteText && vlc.spuTracks.orEmpty().any { it.id == id }) vlc.spuTrack = id
            }
        }
    }

    private var nativeStop: CompletableDeferred<Unit>? = null
    suspend fun awaitNativeStop() { nativeStop?.await() }

    override fun handleStop(): SettableFuture<Void> {
        started = false
        seekingTo = null
        phase = STATE_IDLE
        error = null
        abandonFocus()
        val completion = CompletableDeferred<Unit>()
        nativeStop = completion
        return nativeAction {
            try { vlc.stop(); completion.complete(Unit) }
            catch (e: Exception) { completion.completeExceptionally(e); throw e }
        }
    }

    override fun handleRelease(): SettableFuture<Void> {
        released = true
        abandonFocus()
        view?.let(::detachView)
        vlc.setEventListener(null)
        val release = nativeAction {
            try { vlc.release(); libVlc.release() }
            finally { releaseComplete.complete(Unit) }
        }
        nativeQueue.shutdown()
        return release
    }

    private fun updateTracks() {
        val groups = mutableListOf<Tracks.Group>()
        fun add(description: VlcPlayer.TrackDescription, mime: String, selected: Int) {
            val format = Format.Builder().setLabel(description.name).setSampleMimeType(mime).build()
            val group = TrackGroup("$mime:${description.id}", format)
            groups.add(Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected == description.id)))
        }
        vlc.audioTracks.orEmpty().filter { it.id >= 0 }.forEach { add(it, "audio/unknown", vlc.audioTrack) }
        vlc.spuTracks.orEmpty().filter { it.id >= 0 }.forEach { add(it, MimeTypes.TEXT_VTT, vlc.spuTrack) }
        vlc.currentVideoTrack?.takeIf { it.width > 0 && it.height > 0 }?.let {
            size = VideoSize(it.width, it.height)
            val format = Format.Builder().setSampleMimeType("video/${it.codec}").setWidth(it.width).setHeight(it.height)
                .setFrameRate(if (it.frameRateDen > 0) it.frameRateNum.toFloat() / it.frameRateDen else -1f).build()
            groups.add(Tracks.Group(TrackGroup("vlc-video", format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true)))
        }
        tracks = Tracks(groups)
    }

    private fun onEvent(event: VlcPlayer.Event) {
        if (released || !started) return
        when (event.type) {
            VlcPlayer.Event.Opening -> phase = STATE_BUFFERING
            VlcPlayer.Event.Buffering -> if (phase != STATE_ENDED) {
                phase = if (event.buffering >= 100f) STATE_READY else STATE_BUFFERING
            }
            VlcPlayer.Event.Playing -> {
                phase = STATE_READY
                if (wantsPlay && isHostVisible() && requestFocus()) vlc.volume = 100
                else { wantsPlay = false; vlc.pause() }
                vlc.rate = speed.speed
                applyChosenTracks()
                updateTracks()
            }
            VlcPlayer.Event.Paused -> { phase = STATE_READY; abandonFocus() }
            VlcPlayer.Event.EndReached -> { phase = STATE_ENDED; abandonFocus() }
            VlcPlayer.Event.EncounteredError -> {
                phase = STATE_IDLE
                started = false
                abandonFocus()
                error = PlaybackException("LibVLC playback failed", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
            }
            VlcPlayer.Event.Vout -> { videoRendered = event.voutCount > 0; updateTracks() }
            VlcPlayer.Event.ESAdded, VlcPlayer.Event.ESDeleted, VlcPlayer.Event.ESSelected -> updateTracks()
            VlcPlayer.Event.TimeChanged -> {
                position = event.timeChanged.coerceAtLeast(0)
                seekingTo = null
            }
            VlcPlayer.Event.LengthChanged -> duration = event.lengthChanged
            VlcPlayer.Event.SeekableChanged -> seekable = event.seekable
            else -> return
        }
        invalidateState()
    }
}
