package tv.torrframe.features.player

import tv.torrframe.core.telemetry.TelemetryFeature
import android.content.Context
import android.content.Intent
import android.os.Bundle
import tv.torrframe.core.device.TorrFrameActivity
import androidx.activity.enableEdgeToEdge
import tv.torrframe.core.device.ProvideDeviceProfile
import tv.torrframe.core.device.applyTelevisionOrientation
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tv.torrframe.R
import tv.torrframe.TorrFrameApplication
import tv.torrframe.ui.components.AppLanguage
import tv.torrframe.core.storage.UiTheme
import tv.torrframe.core.localization.withUiLanguage
import tv.torrframe.core.server.LocalServerService
import tv.torrframe.ui.components.TvText
import tv.torrframe.ui.theme.*

/** Stays behind the external player so the local server lease ends when playback returns. */
class PlayerChoiceActivity : TorrFrameActivity() {
    private val graph get() = (application as TorrFrameApplication).graph
    private var players by mutableStateOf<List<ExternalPlayer>?>(null)
    private var message by mutableIntStateOf(0)
    private var waiting by mutableStateOf(false)
    private var ownsLease = false
    private var externalBackgrounded = false
    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(newBase.withUiLanguage()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val television = applyTelevisionOrientation()
        if (!television) enableEdgeToEdge()
        waiting = savedInstanceState?.getBoolean("waiting") == true
        ownsLease = savedInstanceState?.getBoolean("lease") == true
        externalBackgrounded = savedInstanceState?.getBoolean("externalBackgrounded") == true
        if (intent.getStringExtra("stream").isNullOrBlank() || intent.getStringExtra("identity").isNullOrBlank()) { finish(); return }
        setContent {
            val settings by graph.settings.state.collectAsStateWithLifecycle()
            val performance by graph.performance.state.collectAsStateWithLifecycle()
            ProvideDeviceProfile { TorrFrameTheme(settings.uiScalePercent, settings.uiTheme == UiTheme.Light.id,
                settings.uiAccent, settings.animationsEnabled, performance = performance, amoled = settings.uiTheme == UiTheme.Amoled.id) {
                AppLanguage(settings.uiLanguage) {
                    Box(Modifier.fillMaxSize().background(Background)
                        .then(if (television) Modifier else Modifier.safeDrawingPadding()).padding(if (television) 28.dp else 12.dp), contentAlignment = Alignment.Center) {
                        val found = players
                        if (found == null || waiting) TvText(androidx.compose.ui.res.stringResource(R.string.player_loading))
                        else PlayerChoices(found, includeInternal = true, selected = settings.externalPlayer,
                            message = if (message == 0) "" else androidx.compose.ui.res.stringResource(message),
                            choose = ::choose, dismiss = ::finish)
                    }
                }
            } }
        }
        lifecycleScope.launch {
            try {
                graph.ready.await()
                refresh()
                if (!waiting) {
                    val settings = graph.settings.state.value
                    when (val target = playerDestination(settings.playerMode, settings.externalPlayer, players.orEmpty())) {
                        PlayerDestination.Internal -> choose(null)
                        is PlayerDestination.External -> choose(target.player)
                        is PlayerDestination.Choose -> if (target.missingPreferred) message = R.string.player_missing
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message = R.string.player_start_failed; players = emptyList()
            }
        }
    }

    private suspend fun refresh() { players = graph.externalPlayers.available(intent.getStringExtra("stream")) }

    private fun choose(player: ExternalPlayer?) {
        if (waiting) return
        if (player == null) {
            startActivity(Intent(this, PlayerActivity::class.java).putExtras(requireNotNull(intent.extras)))
            finish()
            return
        }
        waiting = true
        lifecycleScope.launch {
            try {
                graph.playback.stopInternal()
                if (graph.settings.state.value.useLocalServer) {
                    graph.server.requireRunning()
                    graph.server.externalPlayback(true); ownsLease = true
                    LocalServerService.start(this@PlayerChoiceActivity)
                }
                startActivity(graph.externalPlayers.intent(player, requireNotNull(intent.getStringExtra("stream")), intent.getStringExtra("title").orEmpty()))
                graph.telemetry.record(setOf(TelemetryFeature.ExternalPlayer), setOf(tv.torrframe.core.telemetry.TelemetryCounter.PlaybackStarts))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                releaseLease(); waiting = false; externalBackgrounded = false
                message = R.string.player_external_failed
                players = try { graph.externalPlayers.available(intent.getStringExtra("stream")) }
                    catch (failure: Exception) { if (failure is CancellationException) throw failure; emptyList() }
            }
        }
    }
    private fun releaseLease() {
        if (ownsLease) { graph.server.externalPlayback(false); ownsLease = false }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("waiting", waiting); outState.putBoolean("lease", ownsLease)
        outState.putBoolean("externalBackgrounded", externalBackgrounded)
        super.onSaveInstanceState(outState)
    }
    override fun onStop() {
        if (waiting && !isChangingConfigurations) externalBackgrounded = true
        super.onStop()
    }
    override fun onResume() {
        super.onResume()
        // Some players forward to another Activity or use singleTask, returning an
        // activity result immediately. Release only after our screen actually returns.
        if (waiting && externalBackgrounded) finish()
    }
    override fun onDestroy() {
        if (!isChangingConfigurations) releaseLease()
        super.onDestroy()
    }
}
