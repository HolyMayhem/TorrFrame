package tv.torrserve.torrentsearch

import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchProvider

class UnifiedSourceTest {
    @Test fun mergesV2IdentitiesAndRetriesDownloadUsingAnotherProvider() = runTest {
        val hash = "ab".repeat(32)
        val magnet = "magnet:?xt=urn:btmh:1220$hash"
        assertEquals(hash, TorrentIdentity.hash(magnet))
        assertEquals(hash, TorrentIdentity.hash(requireNotNull(TorrentIdentity.magnet(hash))))
        fun source(id: String, suffix: String) = object : SearchProvider {
            override val id = id
            override val name = id
            override suspend fun search(query: String, type: MediaType) = listOf(
                TorrentResult(id, name, "Open Film 1080p", reportedHash = hash, torrentUrl = "https://example.test/$suffix")
            )
        }
        val providers = listOf(source("primary", "one"), source("backup", "two"))
        val engine = TorrentSearchEngine(providers, dispatcher = StandardTestDispatcher(testScheduler))
        val snapshot = engine.search(SearchTarget("Open Film"), observedReleases =
            mapOf(hash to ReleaseMetadata(resolution = "720p", audioLanguages = setOf("en")))).last()
        val row = snapshot.results.single()
        assertEquals(setOf("primary", "backup"), row.sourceIds)
        assertEquals("720p", row.release.resolution)
        assertEquals(setOf("en"), row.release.audioLanguages)
        var attempts = 0
        val link = engine.resolveUsing(row) {
            if (++attempts == 1) error("Fixture download failed")
            it as TorrentLink.FileUrl
        }
        assertEquals(2, attempts)
        assertTrue(link.value.endsWith("/two") || link.value.endsWith("/one"))
    }
}
