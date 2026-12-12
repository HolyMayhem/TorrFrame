package tv.torrframe

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.torrentsearch.data.TorrentSearchActions
import tv.torrframe.features.torrentsearch.presentation.*
import tv.torrframe.ui.components.LocalUiLanguage
import tv.torrframe.ui.theme.TorrFrameTheme
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchProvider

@RunWith(AndroidJUnit4::class)
class UnifiedSearchUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val store = ViewModelStore()
    private lateinit var model: TorrentSearchViewModel
    private var calls = 0

    @After fun clear() { compose.runOnUiThread(store::clear) }

    @Test fun resultControlsHandleTouchAndDpadWithoutQueryingProvidersAgain() {
        val first = TorrentResult("test", "Fixture", "Open Film 1080p WEB-DL LostFilm", seeds = 1,
            russianRelease = RussianRelease.Audio, sizeBytes = 1024, magnet = TorrentIdentity.magnet("a".repeat(40)))
        val second = TorrentResult("test", "Fixture", "Open Film 2160p BluRay", seeds = 10,
            sizeBytes = 4000, magnet = TorrentIdentity.magnet("b".repeat(40)))
        val provider = object : SearchProvider {
            override val id = "test"
            override val name = "Fixture"
            override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
                calls++
                return listOf(first, second)
            }
        }
        val jackettCalls = java.util.concurrent.atomic.AtomicInteger()
        val jackett = object : SearchProvider {
            override val id = "jackett"
            override val name = "Jackett"
            override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
                jackettCalls.incrementAndGet()
                return listOf(second.copy(providerId = id, sourceIds = setOf(id)))
            }
        }
        compose.runOnUiThread {
            model = TorrentSearchViewModel(TorrentSearchEngine(listOf(provider)), object : TorrentSearchActions {
                override suspend fun add(row: TorrentResult) = "fixture"
                override suspend fun files(hash: String) = emptyList<TorrentFile>()
            }, SavedStateHandle(), jackettEngine = TorrentSearchEngine(listOf(jackett)),
                unifiedEngine = TorrentSearchEngine(listOf(provider, jackett)))
            store.put("search", model)
            compose.activity.setContent {
                val state by model.state.collectAsState()
                val focus = remember { FocusRequester() }
                TorrFrameTheme(85, false, animationsEnabled = false) {
                    CompositionLocalProvider(LocalUiLanguage provides "ru") { TorrentSearchScreen(state, model, focus, model::close) }
                }
            }
            model.open(SearchTarget("Open Film"))
        }
        compose.waitUntil(5_000) { !model.state.value.searching && model.state.value.snapshot.results.size == 2 }
        val firstTag = "torrentsearch:row:${first.key}"
        val secondTag = "torrentsearch:row:${second.key}"
        fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top(firstTag) < top(secondTag))
        val russian = compose.onNodeWithTag("torrentsearch:russian")
        russian.performTouchInput { click() }
        russian.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        assertTrue(top(secondTag) < top(firstTag))
        assertEquals(1, calls)
        compose.onNodeWithTag("torrentsearch:filters").performTouchInput { click() }
        compose.onNodeWithTag("torrentsearch:facet:Resolution:2160p").performTouchInput { click() }
        assertEquals(setOf("2160p"), model.state.value.filters.values[ReleaseFacet.Resolution])
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("torrentsearch:row:${second.key}").assertExists()
        compose.onNodeWithTag("torrentsearch:row:${first.key}").assertDoesNotExist()
        compose.onNodeWithTag("torrentsearch:sort").performSemanticsAction(SemanticsActions.RequestFocus)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithTag("torrentsearch:sort:SizeSmall").performSemanticsAction(SemanticsActions.RequestFocus)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(ReleaseSort.SizeSmall, model.state.value.sort)
        assertEquals(1, calls)
        compose.onNodeWithTag("torrentsearch:sources").performTouchInput { click() }
        compose.onNodeWithTag("torrentsearch:scope:jackett").performTouchInput { click() }
        compose.waitUntil(5000) { !model.state.value.searching && model.state.value.source == TorrentSearchSource.Jackett }
        assertEquals(1, calls)
        assertEquals(1, jackettCalls.get())
        assertEquals(ReleaseSort.SizeSmall, model.state.value.sort)
        assertFalse(model.state.value.preferRussian)
        assertEquals(listOf("jackett"), model.state.value.snapshot.sources.map { it.id })
    }

    private fun key(code: Int) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        compose.waitForIdle()
    }
}
