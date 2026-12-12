package tv.torrframe

import android.content.Intent
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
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
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.core.models.LibraryItem
import tv.torrframe.core.models.MediaKind
import tv.torrframe.core.models.Metadata
import tv.torrframe.features.catalog.domain.*
import tv.torrframe.features.catalog.presentation.CatalogScreen
import tv.torrframe.features.catalog.presentation.CatalogViewModel
import tv.torrframe.features.catalog.presentation.CatalogDetailsScreen
import tv.torrframe.features.catalog.presentation.CatalogUi
import tv.torrframe.features.library.EpisodeCard
import tv.torrframe.features.library.EpisodeParser
import tv.torrframe.features.library.SeasonFile
import tv.torrframe.features.library.LibraryUi
import tv.torrframe.features.library.LibraryViewModel
import tv.torrframe.features.library.MovieDetailScreen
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

    @Test fun changingServersKeepsLegacyWatchHistoryAndIsolatesDeletion() = runBlocking {
        val name = "test-library-${java.util.UUID.randomUUID()}.sqlite"
        val hash = "b".repeat(40)
        val torrent = tv.torrframe.core.models.Torrent(hash, "Fixture", listOf(tv.torrframe.core.models.TorrentFile(1, "fixture.mkv", 10)))
        app.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null).use { database ->
            database.execSQL("CREATE TABLE library(hash TEXT PRIMARY KEY, source_title TEXT NOT NULL, added_at INTEGER NOT NULL, metadata TEXT, files TEXT NOT NULL DEFAULT '[]')")
            database.execSQL("CREATE TABLE playback(hash TEXT NOT NULL REFERENCES library(hash) ON DELETE CASCADE, file_id INTEGER NOT NULL, position INTEGER NOT NULL, duration INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(hash,file_id))")
            database.execSQL("CREATE TABLE library_origin(hash TEXT PRIMARY KEY REFERENCES library(hash) ON DELETE CASCADE, source TEXT NOT NULL)")
            database.execSQL("CREATE TABLE metadata_cache(cache_key TEXT PRIMARY KEY, payload TEXT, expires_at INTEGER NOT NULL)")
            database.execSQL("INSERT INTO library(hash,source_title,added_at) VALUES(?,?,?)", arrayOf<Any>(hash, torrent.title, 1))
            database.execSQL("INSERT INTO playback VALUES(?,?,?,?,?)", arrayOf<Any>(hash, 1, 24_000, 45_000, 1))
            database.version = 2
        }
        try {
            tv.torrframe.core.database.LibraryStore(app, name).use { store ->
                assertTrue(store.listOn("server-a").isEmpty())
                store.reconcileServer("server-a", listOf(torrent))
                store.reconcileServer("server-b", listOf(torrent))
                store.unbindServer("server-b", hash)
                assertTrue(store.listOn("server-b").isEmpty())
                assertEquals(24_000L, store.listOn("server-a").single().position)
                store.reconcileServer("server-a", emptyList())
                assertTrue(store.listOn("server-a").isEmpty())
                assertEquals(24_000L, store.progress(hash, 1))
                assertEquals(24_000L, store.resumePosition(hash, 1))
                store.checkpoint(hash, 1, 45_000, 45_000)
                assertEquals(45_000L, store.progress(hash, 1))
                assertEquals(0L, store.resumePosition(hash, 1))
            }
        } finally { app.deleteDatabase(name) }
    }

    @Test fun unreadableCredentialsKeepOrdinarySettingsUsable() = runBlocking {
        val name = "test-settings-${java.util.UUID.randomUUID()}"
        val context = object : android.content.ContextWrapper(app) {
            override fun getSharedPreferences(key: String, mode: Int) = super.getSharedPreferences(name, mode)
        }
        try {
            context.getSharedPreferences(name, 0).edit().putString("jackettKey", "%%%").putString("cubToken", "%%%")
                .putBoolean("jackettEnabled", true).putString("uiLanguage", "en").putInt("uiScalePercent", 105).commit()
            val store = tv.torrframe.core.storage.SettingsStore(context)
            store.load()
            assertEquals("en", store.state.value.uiLanguage)
            assertEquals(105, store.state.value.uiScalePercent)
            assertFalse(store.state.value.jackettEnabled)
            assertEquals(setOf("jackettKey", "cubToken"), store.credentialRecovery.value)
            store.update { it.copy(resume = false) }
            assertFalse(store.state.value.resume)
        } finally { app.deleteSharedPreferences(name) }
    }

    @Test fun performancePreferencesAndExplicitLanChoiceSurviveReload() = runBlocking {
        val name = "test-performance-${java.util.UUID.randomUUID()}"
        val context = object : android.content.ContextWrapper(app) {
            override fun getSharedPreferences(key: String, mode: Int) = super.getSharedPreferences(name, mode)
        }
        try {
            val fresh = tv.torrframe.core.storage.SettingsStore(context).also { it.load() }
            assertFalse(fresh.state.value.lanAccess)
            assertEquals(tv.torrframe.core.performance.PerformanceProfile.Automatic, fresh.state.value.performance.profile)
            val prefs = context.getSharedPreferences(name, 0)
            assertTrue(prefs.edit().clear().putInt("cacheMb", 96).putBoolean("animationsEnabled", false)
                .putBoolean("lanAccess", true).commit())
            val migrated = tv.torrframe.core.storage.SettingsStore(context).also { it.load() }
            assertEquals(96, migrated.state.value.cacheMb)
            assertFalse(migrated.state.value.animationsEnabled)
            assertTrue(migrated.state.value.lanAccess)
            assertEquals(tv.torrframe.core.performance.PerformanceProfile.Custom, migrated.state.value.performance.profile)
            migrated.update { it.copy(cacheMb = 16, animationsEnabled = true, performance = it.performance.copy(imageCacheMb = 32)) }
            val reloaded = tv.torrframe.core.storage.SettingsStore(context).also { it.load() }
            assertEquals(16, reloaded.state.value.cacheMb)
            assertEquals(32, reloaded.state.value.performance.imageCacheMb)
            assertTrue(reloaded.state.value.animationsEnabled)
            assertTrue(reloaded.state.value.lanAccess)
        } finally { app.deleteSharedPreferences(name) }
    }

    @Test fun pauseLabelRemainsOneLineInNarrowControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ProvideDeviceProfile {
                        TorrFrameTheme(110, animationsEnabled = false) {
                            Box(Modifier.width(110.dp)) {
                                tv.torrframe.ui.components.TvAction("Пауза", primary = true, singleLine = true, translate = false) {}
                            }
                        }
                    }
                }
            }
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Пауза", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val label = layouts.single()
            assertEquals(1, label.lineCount)
            assertFalse(label.isLineEllipsized(0))
        }
    }

    @Test fun episodeFocusCoversWholeCardAndInfoKeepsItsOwnAction() {
        var plays = 0
        var details = 0
        val file = TorrentFile(1, "Example.S01E02.mkv", 1024)
        val entry = SeasonFile(file, EpisodeParser.parse(file.path))
        fun press(key: Int) {
            instrumentation.sendKeyDownUpSync(key)
            compose.waitForIdle()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ProvideDeviceProfile {
                        TorrFrameTheme(animationsEnabled = false) {
                            Box(Modifier.width(420.dp)) {
                                EpisodeCard(entry, null, modifier = Modifier.testTag("test:episode"),
                                    enabled = true, play = { plays++ }, showInfo = { details++ })
                            }
                        }
                    }
                }
            }
            val card = compose.onNodeWithTag("test:episode")
            val info = compose.onNodeWithTag("movie:file-info:1")
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            card.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
            assertTrue(card.fetchSemanticsNode().boundsInRoot.right > info.fetchSemanticsNode().boundsInRoot.right)
            fun outerEdge() = card.captureToImage().toPixelMap().let { it[it.width - 1, it.height / 2] }
            val highlighted = outerEdge()
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            info.assertIsFocused()
            card.assertIsNotFocused()
            assertNotEquals(highlighted, outerEdge())
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(1, details)
            assertEquals(0, plays)
            press(KeyEvent.KEYCODE_DPAD_LEFT)
            card.assertIsFocused()
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            info.performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(1, plays)
                assertEquals(2, details)
            }
        }
    }

    @Test fun detailActionsAreReachableAndBackHasRoomForItsOutline() {
        val libraryVisible = mutableStateOf(true)
        var catalogSearches = 0
        val catalog = CatalogItem(CatalogRef(1, CatalogType.Movie), "Fixture movie")
        val series = LibraryItem("a".repeat(40), "Fixture series", 0,
            metadata = Metadata("Manual", "", "Fixture series", "", 2022, MediaKind.Tv,
                overview = "A description long enough to show the details action. ".repeat(20)))
        fun press(key: Int) {
            instrumentation.sendKeyDownUpSync(key)
            compose.waitForIdle()
        }
        val models = ViewModelStore()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val library = LibraryViewModel(app.graph).also { models.put("library", it) }
                    activity.setContent {
                        ProvideDeviceProfile {
                            TorrFrameTheme(animationsEnabled = false) {
                                if (libraryVisible.value) MovieDetailScreen(series, LibraryUi(), library, {},
                                    torrentSearch = {}, play = { _, _ -> })
                                else CatalogDetailsScreen(CatalogUi(selected = catalog.ref, listsReady = true,
                                    details = CatalogLoad(CatalogDetails(catalog, "", emptyList(), null, emptyList(), emptyList()))),
                                    back = {}, torrentSearch = { catalogSearches++ }, toggleList = { _, _ -> }, retry = {})
                            }
                        }
                    }
                }
                val libraryBack = compose.onNodeWithTag("movie:back")
                val hero = compose.onNodeWithTag("movie:hero").fetchSemanticsNode().boundsInRoot
                val arrow = libraryBack.fetchSemanticsNode().boundsInRoot
                assertTrue(arrow.left > hero.left && arrow.top > hero.top)
                val search = compose.onNodeWithTag("movie:torrentsearch")
                val details = compose.onNodeWithTag("movie:overview:details")
                assertEquals(search.fetchSemanticsNode().boundsInRoot.center.y, details.fetchSemanticsNode().boundsInRoot.center.y, 1f)
                search.performSemanticsAction(SemanticsActions.RequestFocus)
                press(KeyEvent.KEYCODE_DPAD_RIGHT)
                details.assertIsFocused()
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                compose.onNodeWithTag("movie:series-details").assertIsDisplayed()
                press(KeyEvent.KEYCODE_BACK)
                details.assertIsFocused()

                compose.runOnIdle { libraryVisible.value = false }
                val catalogBack = compose.onNodeWithTag("catalog:back")
                val catalogSearch = compose.onNodeWithTag("catalog:all-search")
                catalogBack.assertIsFocused()
                compose.onNodeWithTag("catalog:torrentsearch").assertDoesNotExist()
                compose.onNodeWithTag("catalog:jackett").assertDoesNotExist()
                press(KeyEvent.KEYCODE_DPAD_RIGHT)
                catalogSearch.assertIsFocused()
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                assertEquals(1, catalogSearches)
            }
        } finally { compose.runOnUiThread(models::clear) }
    }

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
