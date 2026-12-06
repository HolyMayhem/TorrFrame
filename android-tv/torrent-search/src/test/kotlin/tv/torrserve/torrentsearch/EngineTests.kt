package tv.torrserve.torrentsearch

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchProvider
import tv.torrserve.torrentsearch.provider.SearchFailure

@OptIn(ExperimentalCoroutinesApi::class)
class EngineTests {
    private fun row(id:Int,seeds:Long?,provider:String="p")=TorrentResult(provider,provider,"Film 1080p WEB-DL - Group$id",seeds,
        magnet=TorrentIdentity.magnet("%040x".format(id)))
    private fun provider(name:String,search:suspend () -> List<TorrentResult>)=object:SearchProvider {
        override val id=name;override val name=name
        override suspend fun search(query:String,type:MediaType)=search()
    }
    @Test fun parallelBatchesRemainSeedSortedAndHashDuplicatesMergeWithoutInflatingCounts()=runTest {
        val snapshots=mutableListOf<SearchSnapshot>()
        val fast=provider("fast") { delay(10);listOf(row(1,1,"fast"),row(2,0,"fast"),row(3,null,"fast")) }
        val slow=provider("slow") { delay(50);listOf(row(4,100,"slow"),row(1,20,"slow")) }
        val engine=TorrentSearchEngine(listOf(fast,slow),dispatcher=StandardTestDispatcher(testScheduler))
        val job=launch { engine.search(SearchTarget("Film",year=2024)).toList(snapshots) }
        runCurrent();advanceTimeBy(11);runCurrent()
        assertEquals(listOf(1L,0L,null),snapshots.last().results.map { it.seeds });assertTrue(snapshots.last().searching)
        advanceUntilIdle();job.join()
        val final=snapshots.last();assertFalse(final.searching)
        assertEquals(listOf(100L,20L,0L,null),final.results.map { it.seeds })
        assertEquals(4,final.results.size);assertEquals(setOf("fast","slow"),final.results[1].trackers)
        snapshots.forEach { assertEquals(it.results.sortedWith(TorrentSearchEngine.order),it.results) }
    }
    @Test fun failedAndTimedOutSourcesDoNotDiscardHealthyOrPartialResults()=runTest {
        var calls=0
        val partial=provider("partial") { if(calls++==0)listOf(row(1,5,"partial"))else error("broken second query") }
        val blocked=provider("blocked") { awaitCancellation() }
        val healthy=provider("healthy") { listOf(row(2,9,"healthy")) }
        val engine=TorrentSearchEngine(listOf(partial,blocked,healthy),sourceTimeout=100,dispatcher=StandardTestDispatcher(testScheduler))
        val final=engine.search(SearchTarget("Фильм","Film",2024)).last()
        assertEquals(listOf(9L,5L),final.results.map { it.seeds })
        assertEquals(SourcePhase.Partial,final.sources.first { it.id=="partial" }.phase)
        assertEquals(SourcePhase.TimedOut,final.sources.first { it.id=="blocked" }.phase)
        assertFalse(final.searching)
    }
    @Test fun cancellingTheSearchCancelsProviderWork()=runTest {
        var cancelled=false
        val slow=provider("slow") { try { awaitCancellation() }finally { cancelled=true } }
        val engine=TorrentSearchEngine(listOf(slow),dispatcher=StandardTestDispatcher(testScheduler))
        val job=launch { engine.search(SearchTarget("Film")).collect() };runCurrent();job.cancelAndJoin()
        assertTrue(cancelled)
    }
    @Test fun sourcesWithUnsupportedMediaTypeAreNotRequested()=runTest {
        var called=false
        val movie=object:SearchProvider {
            override val id="movie";override val name="movie";override val types=setOf(MediaType.Movie)
            override suspend fun search(query:String,type:MediaType):List<TorrentResult> { called=true;return emptyList() }
        }
        val final=TorrentSearchEngine(listOf(movie),dispatcher=StandardTestDispatcher(testScheduler)).search(SearchTarget("Show",type=MediaType.Series)).last()
        assertFalse(called);assertFalse(final.searching);assertTrue(final.sources.isEmpty())
    }
    @Test fun boundedResultsRetainHighestSeededTorrents()=runTest {
        val source=provider("p") { (1..100).map { row(it,it.toLong()) } }
        val final=TorrentSearchEngine(listOf(source),maxResults=5,dispatcher=StandardTestDispatcher(testScheduler)).search(SearchTarget("Film")).last()
        assertEquals(listOf(100L,99L,98L,97L,96L),final.results.map { it.seeds })
    }
    @Test fun hashIdentityAcceptsEncodedAndBase32BtihButRejectsOtherSchemes() {
        val hash="0000000000000000000000000000000000000000"
        assertEquals(hash,TorrentIdentity.hash("magnet:?dn=test&xt=urn%3Abtih%3A$hash"))
        assertEquals(hash,TorrentIdentity.hash("magnet:?xt=urn:btih:"+"A".repeat(32)))
        assertNull(TorrentIdentity.hash("https://site/?xt=urn:btih:$hash"))
        assertNull(TorrentIdentity.hash("magnet:?xt=urn:btih:bad"))
        assertNull(TorrentIdentity.web("file:///etc/passwd"));assertNull(TorrentIdentity.web("https://user:pass@site/path"))
    }
    @Test fun queriesStartWithoutYearAndNormalizeUnicodeBeforeAlternatives() {
        assertEquals(listOf("Interstellar","Интерстеллар","Interstellar 2014"),
            SearchTarget("Интерстеллар","Interstellar",2014).queries())
        assertEquals(listOf("Show","Show 2020"),SearchTarget("Show","Show",2020,MediaType.Series).queries())
        assertEquals(listOf("Film","Film 2024"),SearchTarget("Film (2024)","Film 2024",2024).queries())
        assertEquals(listOf("L'Arrivée - Film", "L'Arrivee - Film", "L'Arrivée - Film 1896"),
            SearchTarget(" L’Arrive\u0301e\u00a0— Film ", "L'Arrivée - Film", 1896).queries())
        assertEquals(listOf("Пионер Один", "Пионер Один 2010"),
            SearchTarget("Пионер Один", "Pioneer One", 2010).queries(SearchTitleMode.Russian))
        assertTrue(SearchTarget("",year=2024).queries().isEmpty())
    }

    @Test fun failuresAndAttemptDeadlinesAllowTheNextNameButAccessDenialsStop() = runTest {
        val target = SearchTarget("Фильм", "Film", 2024)
        val denied = mutableListOf<String>()
        val found = object : SearchProvider {
            override val id = "found"
            override val name = "Found"
            override suspend fun search(query: String, type: MediaType) = when (query) {
                "Film" -> throw SearchFailure(SourcePhase.InvalidResponse)
                "Фильм" -> { delay(3_000); emptyList() }
                "Film 2024" -> listOf(row(1, 4))
                else -> emptyList()
            }
        }
        val blocked = object : SearchProvider {
            override val id = "blocked"
            override val name = "Blocked"
            override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
                denied += query
                throw SearchFailure.http(403)
            }
        }
        val engine = TorrentSearchEngine(listOf(found, blocked), dispatcher = StandardTestDispatcher(testScheduler))
        val final = engine.search(target, TorrentSearchOptions(sourceTimeoutMs = 5_000)).last()
        assertEquals(listOf("Film"), denied)
        assertEquals(SourcePhase.AccessRestricted, final.sources.first { it.id == "blocked" }.phase)
        assertEquals(SourcePhase.Partial, final.sources.first { it.id == "found" }.phase)
        assertEquals(1, final.results.size)
    }

    @Test fun aSufficientRelevantFirstBatchDoesNotSendFallbackQueries() = runTest {
        var calls = 0
        val source = provider("p") { calls++; (1..10).map { row(it, 9) } }
        val engine = TorrentSearchEngine(listOf(source), dispatcher = StandardTestDispatcher(testScheduler))
        val final = engine.search(SearchTarget("Фильм", "Film", 2024), TorrentSearchOptions(preferRussian = false)).last()
        assertEquals(1, calls)
        assertEquals(10, final.sources.single().count)
    }

    @Test fun languagePreferenceRunsLocalizedNameOnceWithoutFilteringOthers() = runTest {
        val calls = mutableListOf<String>()
        val target = SearchTarget("Фильм", "Film", 2024, aliases = listOf(SearchAlias("Альт", "ru")))
        var languageHint = false
        val source = object : SearchProvider {
            override val id = "p"
            override val name = "p"
            override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
                calls += query
                return if (query == "Film") (1..8).map { id ->
                    val title = if (languageHint) "Film 1080p Russian Audio" else "Film / Фильм 1080p"
                    row(id, 50).copy(title = title, russianRelease = RussianRelease.fromTitle(title))
                } else listOf(row(9, null).copy(title = "Фильм 1080p", reportedRussianAudio = true))
            }
        }
        val engine = TorrentSearchEngine(listOf(source), dispatcher = StandardTestDispatcher(testScheduler))
        val found = engine.search(target).last().results
        assertEquals(listOf("Film", "Фильм"), calls)
        assertEquals(9, found.size)
        assertTrue(found.first().reportedRussianAudio)
        assertTrue(found.drop(1).all { it.russianRelease == RussianRelease.Unknown })
        calls.clear()
        languageHint = true
        assertEquals(8, engine.search(target).last().results.size)
        assertEquals(listOf("Film"), calls)
    }

    @Test fun sparsePrimaryResultsTryAtMostOneAliasAndOneDatedQuery() = runTest {
        val calls = mutableListOf<String>()
        val target = SearchTarget("Фильм", "Film", 2024, aliases = listOf(
            SearchAlias("Первый", "ru"), SearchAlias("Второй", "ru"), SearchAlias("Première", "fr")
        ))
        val source = object : SearchProvider {
            override val id = "p"
            override val name = "p"
            override suspend fun search(query: String, type: MediaType): List<TorrentResult> {
                calls += query
                return if (query == "Film 2024") listOf(row(1, 3).copy(title = "Первый (2024) 1080p"))
                    else emptyList()
            }
        }
        val engine = TorrentSearchEngine(listOf(source), dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(1, engine.search(target).last().results.size)
        assertEquals(listOf("Film", "Фильм", "Первый", "Film 2024"), calls)
    }

    @Test fun irrelevantRowsAndWrongKnownYearOrTypeDoNotInflateTheFilterCount() = runTest {
        val rows = listOf(
            row(1, null).copy(title = "[Group] Фильм / Film (2024) 1080p"),
            row(2, 20).copy(title = "Film (1987) 1080p"),
            row(3, 10).copy(title = "Collection including Film"),
            row(4, 20).copy(title = "Film S01E01", mediaType = MediaType.Series),
            row(5, 14).copy(title = "Film (2024) Trailer"),
            row(6, 0).copy(title = "Film 2024 720p"),
        )
        val engine = TorrentSearchEngine(listOf(provider("p") { rows }), dispatcher = StandardTestDispatcher(testScheduler))
        val target = SearchTarget("Фильм", "Film", 2024)
        val complete = engine.search(target, TorrentSearchOptions(hideZeroSeeds = true)).last()
        assertEquals(listOf(rows[0].key), complete.results.map { it.key })
        assertNull(complete.results.single().seeds)
        assertEquals(1, complete.hiddenByFilters)
        val filtered = engine.search(target, TorrentSearchOptions(minSeeds = 5)).last()
        assertTrue(filtered.results.isEmpty())
        assertEquals(2, filtered.hiddenByFilters)
        assertEquals(2, filtered.sources.single().count)
    }

    @Test fun separateDownloadsOnTheSameDetailsPageStaySeparate() = runTest {
        fun downloadable(file: String) = TorrentResult("p", "p", "Film 1080p",
            torrentUrl = "https://example.test/$file", detailsUrl = "https://example.test/topic")
        val source = provider("p") { listOf(downloadable("a"), downloadable("b"), downloadable("a")) }
        val final = TorrentSearchEngine(listOf(source), dispatcher = StandardTestDispatcher(testScheduler)).search(SearchTarget("Film")).last()
        assertEquals(2, final.sources.single().count)
        assertEquals(2, final.results.size)
    }
    @Test fun qualityIsDerivedWithoutGuessingUnknownNames() {
        assertEquals("2160p · WEB-DL · HDR",VideoQuality.from("Film.2160p.WEB-DL.HDR10.x265"))
        assertEquals("1080p · BluRay",VideoQuality.from("Film 1080p Blu-Ray"))
        assertEquals("",VideoQuality.from("Film title"))
    }
}
