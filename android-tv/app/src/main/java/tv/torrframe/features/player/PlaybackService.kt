package tv.torrframe.features.player

import tv.torrframe.core.telemetry.TelemetryFeature
import android.content.Context
import tv.torrframe.core.localization.withUiLanguage
import android.content.Intent
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.datasource.DefaultDataSource
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import kotlinx.coroutines.*
import tv.torrframe.TorrFrameApplication

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val graph get() = (application as TorrFrameApplication).graph
    private var fallbackAttempted = false
    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(newBase.withUiLanguage()) }
    override fun onCreate() {
        super.onCreate(); graph.server.playbackOwned = true
        val television = tv.torrframe.core.device.DeviceHardware.read(this).type == tv.torrframe.core.device.DeviceType.TV
        val s = graph.settings.state.value
        val source = DefaultMediaSourceFactory(this).setDataSourceFactory(DefaultDataSource.Factory(this, DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(60_000)))
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
            .setExtensionRendererMode(if (s.builtInPlayer.decoder == AudioDecoder.Ffmpeg)
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        val player = ExoPlayer.Builder(this, renderers).setMediaSourceFactory(source).setHandleAudioBecomingNoisy(true).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setWakeMode(C.WAKE_MODE_LOCAL)
            addAnalyticsListener(object : AnalyticsListener {
                override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                    initializedTimestampMs: Long, initializationDurationMs: Long) {
                    android.util.Log.i("TorrFramePlayback", "Audio decoder: $decoderName")
                }
            })
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(s.audioLanguage.ifBlank { null })
                .setPreferredTextLanguage(s.subtitleLanguage.ifBlank { null }).build()
            addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    val av = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_VIDEO }
                    if (av && video.none { it.isSupported } && currentMediaItem != null) {
                        scope.launch {
                            if (session?.player === this@apply) switchToCompatibility(softwareOnly = true)
                        }
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (error.errorCode in compatibilityErrors) scope.launch {
                        if (session?.player === this@apply) switchToCompatibility(softwareOnly = error.errorCode in decoderErrors)
                    }
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) graph.telemetry.record(TelemetryFeature.BuiltinPlayer) else checkpoint()
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (playWhenReady && !graph.playback.hasVisibleHost) pause()
                }
            })
        }
        graph.playback.attach(player, ::checkpoint)
        session = MediaSession.Builder(this, player).setCallback(object : MediaSession.Callback {
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                if (controller.packageName == packageName) MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(compatibilityCommand).build()).build()
                else if (controller.isTrusted)
                    super.onConnect(session, controller) else MediaSession.ConnectionResult.reject()
            override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand, args: android.os.Bundle): com.google.common.util.concurrent.ListenableFuture<SessionResult> {
                if (controller.packageName != packageName || customCommand != compatibilityCommand)
                    return super.onCustomCommand(session, controller, customCommand, args)
                val changed = switchToCompatibility()
                return com.google.common.util.concurrent.Futures.immediateFuture(SessionResult(
                    if (changed) SessionResult.RESULT_SUCCESS else SessionResult.RESULT_ERROR_INVALID_STATE))
            }
        }).build()
        scope.launch { try { graph.ready.await(); graph.server.requireRunning() } catch (e: Exception) { if (e is CancellationException) throw e; stopSelf() } }
        scope.launch {
            graph.settings.state.map { it.builtInPlayer }.distinctUntilChanged().collect { options ->
                session?.player?.setPlaybackSpeed(options.speed)
                (session?.player as? ExoPlayer)?.apply {
                    skipSilenceEnabled = options.skipSilence
                    setVideoChangeFrameRateStrategy(if (television && options.matchFrameRate)
                        C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                }
            }
        }
        scope.launch { while (isActive) { delay(30_000); checkpoint() } }
    }
    private fun switchToCompatibility(softwareOnly: Boolean = false): Boolean {
        val current = session ?: return false
        val previous = current.player
        if (previous is VlcPlaybackPlayer) return true
        val item = previous.currentMediaItem ?: return false
        if (fallbackAttempted || !graph.playback.hasVisibleHost) return false
        fallbackAttempted = true
        val compatible = try { VlcPlaybackPlayer(this, graph.settings.state.value, softwareOnly) { graph.playback.hasVisibleHost } }
        catch (error: RuntimeException) {
            android.util.Log.w("TorrFramePlayback", "Could not initialize LibVLC", error)
            return false
        } catch (error: LinkageError) {
            android.util.Log.w("TorrFramePlayback", "Could not load LibVLC", error)
            return false
        }
        val position = previous.currentPosition.coerceAtLeast(0)
        val play = previous.playWhenReady
        compatible.setMediaItem(item, position)
        current.player = compatible
        graph.playback.attach(compatible, ::checkpoint)
        previous.release()
        compatible.playWhenReady = play
        compatible.prepare()
        android.util.Log.i("TorrFramePlayback", "Switched to LibVLC (softwareOnly=$softwareOnly)")
        return true
    }
    private fun checkpoint() {
        val player = session?.player ?: return
        val identity = player.currentMediaItem?.mediaId?.split(':') ?: return
        val hash = identity.getOrNull(0) ?: return
        // Only library torrent identities have a history row. Preview/invalid media
        // IDs must not cause a foreign-key failure when controls stop the session.
        if (!hash.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))) return
        val file = identity.getOrNull(1)?.toIntOrNull() ?: return
        val position = player.currentPosition; val duration = player.duration.coerceAtLeast(0)
        graph.scope.launch { graph.store.checkpoint(hash, file, position, duration) }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (graph.playback.state.value.stopping) stopForeground(STOP_FOREGROUND_REMOVE)
        else super.onUpdateNotification(session, startInForegroundRequired)
    }
    override fun onDestroy() {
        checkpoint()
        val player = session?.player
        player?.let(graph.playback::detach)
        session?.release()
        session = null
        player?.release()
        scope.cancel()
        graph.scope.launch {
            if (player is VlcPlaybackPlayer) player.releaseComplete.await()
            graph.server.playbackOwned = false
            graph.playback.serviceStopped()
            graph.server.scheduleIdleStop()
        }
        super.onDestroy()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { if (!graph.playback.hasVisibleHost) { graph.playback.stopInternal(); stopSelf() } }
}

internal val compatibilityCommand = SessionCommand("tv.torrframe.PLAY_WITH_LIBVLC", android.os.Bundle.EMPTY)
private val decoderErrors = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
)
private val compatibilityErrors = decoderErrors + setOf(
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
)
