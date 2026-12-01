package tv.torrframe

import android.content.Intent
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import tv.torrframe.core.device.DeviceHardware
import tv.torrframe.core.device.DeviceType
import tv.torrframe.core.device.ProvideDeviceProfile
import tv.torrframe.features.catalog.domain.*
import tv.torrframe.features.catalog.presentation.CatalogScreen
import tv.torrframe.features.catalog.presentation.CatalogViewModel
import tv.torrframe.ui.theme.TorrFrameTheme
import tv.torrframe.features.player.PlayerActivity
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class UniversalAndroidDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as TorrFrameApplication

    @Test fun onePackageHasBothLauncherEntriesAndAnAdaptiveIcon() {
        for (category in listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(app.packageName)
            assertEquals(MainActivity::class.java.name, app.packageManager.resolveActivity(intent, 0)?.activityInfo?.name)
        }
        assertTrue(app.applicationInfo.loadIcon(app.packageManager) is android.graphics.drawable.AdaptiveIconDrawable)
        assertNotEquals(0, app.applicationInfo.banner)
    }

    @Test fun builtInServerRestartsWithTheSameCacheSettings() = runBlocking {
        val graph = app.graph
        graph.ready.await()
        assumeTrue(graph.settings.state.value.useLocalServer)
        graph.server.requireRunning()
        val version = graph.api.version()
        val cache = graph.api.settings().getLong("CacheSize")
        assertTrue(version.startsWith("MatriX"))
        val before = graph.server.state.value
        graph.server.start()
        assertEquals(before, graph.server.state.value)
        graph.server.stop()
        assertEquals(tv.torrframe.core.server.ServerState.Stopped, graph.server.state.value)
        graph.server.start()
        assertEquals(version, graph.api.version())
        assertEquals(cache, graph.api.settings().getLong("CacheSize"))
        assertTrue(graph.server.state.value is tv.torrframe.core.server.ServerState.Running)
    }

    @Test fun touchScrollsCardsOpensContextAndSearchesWithIme() {
        val hardware = DeviceHardware.read(app)
        assumeTrue(hardware.touch && hardware.type != DeviceType.TV)
        val items = (1..18).map { CatalogItem(CatalogRef(it, CatalogType.Movie), "Fixture $it") }
        val repository = object : CatalogRepository {
            override fun section(section: CatalogSection, language: String, page: Int, force: Boolean) =
                flowOf(CatalogLoad(data = CatalogPage(items, page, 1)))
            override fun search(query: String, language: String, page: Int, force: Boolean) =
                flowOf(CatalogLoad(data = CatalogPage(items.filter { query in it.title }, page, 1)))
            override fun related(ref: CatalogRef, source: CatalogRelatedSource, language: String, page: Int, force: Boolean) =
                flowOf(CatalogLoad(data = CatalogPage(emptyList(), page, 1)))
            override fun discover(filter: CatalogFilter, type: CatalogType, language: String, page: Int, force: Boolean) =
                flowOf(CatalogLoad(data = CatalogPage(items, page, 1)))
            override fun details(ref: CatalogRef, language: String, force: Boolean) =
                flowOf(CatalogLoad(data = CatalogDetails(items.first { it.ref == ref }, "Synopsis", emptyList(), null,
                    emptyList(), emptyList(), null, null)))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val viewModel = CatalogViewModel(repository, MutableStateFlow("en-US"), SavedStateHandle())
                activity.setContent {
                    val state by viewModel.state.collectAsState()
                    ProvideDeviceProfile {
                        TorrFrameTheme(100, animationsEnabled = false) {
                            CatalogScreen(state, viewModel, remember { FocusRequester() })
                        }
                    }
                }
            }
            val first = hasTestTag("catalog:card:movie:1") and hasAnyAncestor(hasTestTag("catalog:row:TrendingMovies"))
            await(first)
            compose.onNode(first).performTouchInput { longClick() }
            compose.onNodeWithTag("catalog:list-menu").assertIsDisplayed()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.onNodeWithTag("catalog:list-menu").assertDoesNotExist()
            val row = compose.onNodeWithTag("catalog:row:TrendingMovies")
            row.performTouchInput { swipeLeft() }
            compose.waitUntil(5_000) {
                row.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value() > 0
            }
            compose.onNodeWithTag("catalog:search").performTouchInput { click() }
            compose.onNodeWithTag("dialog:editor").performTextInput("Fixture 18")
            compose.onNodeWithTag("dialog:editor").performImeAction()
            val result = hasTestTag("catalog:card:movie:18") and hasAnyAncestor(hasTestTag("catalog:results"))
            await(result)
            compose.onNode(result).assertIsNotFocused().performTouchInput { click() }
            await(hasTestTag("catalog:details"))
        }
    }

    @Test fun handheldPlayerSeeksByDraggingAndRetainsPositionOnRecreation() {
        val hardware = DeviceHardware.read(app)
        assumeTrue(hardware.touch && hardware.type != DeviceType.TV)
        val file = File.createTempFile("player-control", ".wav", app.cacheDir).apply { writeBytes(silentWave()) }
        val intent = Intent(app, PlayerActivity::class.java).putExtra("stream", android.net.Uri.fromFile(file).toString())
            .putExtra("identity", "universal-controls").putExtra("title", "Player controls")
        try {
            ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
                val state = app.graph.playback.state
                compose.waitUntil(20_000) { state.value.seekable && state.value.playing }
                if (compose.onAllNodesWithTag("player:play").fetchSemanticsNodes().isEmpty()) {
                    compose.onNodeWithTag("player:hidden").performTouchInput { click() }
                }
                compose.onNodeWithTag("player:play").performTouchInput { click() }
                compose.waitUntil(5_000) { !state.value.playWhenReady }
                compose.onNodeWithTag("player:seek").performTouchInput {
                    swipe(Offset(width * .20f, centerY), Offset(width * .75f, centerY), 450)
                }
                compose.waitUntil(5_000) { state.value.position in 32_000L..36_000L }
                compose.onNodeWithTag("player:fullscreen").performTouchInput { click() }
                scenario.recreate()
                compose.waitUntil(10_000) { state.value.seekable && state.value.position in 32_000L..36_000L }
                assertFalse(state.value.playWhenReady)
                compose.onNodeWithTag("player:play").assertIsDisplayed()
            }
        } finally { file.delete() }
    }

    private fun silentWave(): ByteArray {
        val sampleRate = 16_000
        val samples = sampleRate * 45
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(sampleRate); putInt(sampleRate * 2)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }.array()
    }

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(12_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
}
