package tv.torrframe.features.torrentsearch.data

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.network.Http
import tv.torrframe.core.storage.*
import tv.torrframe.features.search.JackettClient
import tv.torrframe.phoneRemote.api.RemoteJson
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchFailure
import java.util.concurrent.TimeUnit

class ExternalProvidersTest {
    private val hash = "1234567890abcdef1234567890abcdef12345678"
    private val magnet = "magnet:?xt=urn:btih:$hash"
    private val movie = SearchTarget("Open Film", type = MediaType.Movie)
    private val series = SearchTarget("Открытый сериал", "Open Series", 2024, MediaType.Series, 40)
    private fun MockWebServer.response(body: String, status: Int = 200) = enqueue(MockResponse().setResponseCode(status).setBody(body))
    private fun MockWebServer.request() = requireNotNull(takeRequest(2, TimeUnit.SECONDS))
    private fun provider(source: ExternalSearchSource, settings: Settings): ExternalSearchProvider {
        val http = Http()
        return ExternalSearchProvider(source, { settings }, TorrentSearchNetwork(http), JackettClient(http))
    }
    private fun MockWebServer.settings(source: ExternalSearchSource, key: String = "") = Settings(
        torrServerUrl = url("/server/").toString(), useLocalServer = false,
    ).withSearchSource(source, SearchSourceSettings(true, url("/proxy/").toString(), key))

    @Test fun prowlarrUsesSearchApiAndBackupKeyAndIgnoresUsenet() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { backup ->
                val source = ExternalSearchSource.Prowlarr
                val initial = primary.settings(source, "primary-fixture")
                val settings = initial.withSearchSource(source, initial.searchSource(source).copy(
                    backupUrl = backup.url("/reserve/").toString(), backupKey = "reserve-fixture"))
                primary.response("{}", 503)
                backup.response("""[
                    {"protocol":"usenet","title":"Open Film","downloadUrl":"/skip"},
                    {"protocol":"torrent","title":"Open Film 1080p","downloadUrl":"download/film",
                     "seeders":15,"size":12800,"infoHash":"$hash","publishDate":"2024-01-03T11:00:00Z"},
                    {"protocol":"torrent","title":"","downloadUrl":"/malformed"}
                ]""")
                val adapter = provider(source, settings)
                val result = adapter.searchBatch(movie.title, movie)
                assertEquals(SourcePhase.InvalidResponse, result.issue)
                assertEquals(hash, result.rows.single().infoHash)
                assertEquals(15L, result.rows.single().seeds)
                val original = primary.request()
                val reserve = backup.request()
                assertEquals("primary-fixture", original.getHeader("X-Api-Key"))
                assertEquals("reserve-fixture", reserve.getHeader("X-Api-Key"))
                assertEquals("/proxy/api/v1/search", original.requestUrl?.encodedPath)
                assertEquals("2000", original.requestUrl?.queryParameter("categories"))
                assertEquals("Open Film", original.requestUrl?.queryParameter("query"))
                val link = adapter.resolve(result.rows.single()) as TorrentLink.FileUrl
                assertEquals("reserve-fixture", link.headers["X-Api-Key"])
                assertFalse(link.toString().contains("reserve-fixture"))
            }
        }
    }

    @Test fun jacRedUsesItsJsonContractAndKeepsMissingCountsUnknown() = runBlocking {
        MockWebServer().use { server ->
            val source = ExternalSearchSource.JacRed
            server.response("""{"Results":[{"Title":"Open Series S01E01","MagnetUri":"$magnet","Tracker":"Fixture"}]}""")
            val adapter = provider(source, server.settings(source, "jacred-fixture"))
            val result = adapter.searchBatch(series.title, series).rows.single()
            assertEquals(hash, result.infoHash)
            assertNull(result.seeds)
            assertNull(result.peers)
            val actual = server.request()
            assertEquals("/proxy/api/v2.0/indexers/all/results", actual.requestUrl?.encodedPath)
            assertEquals("5000", actual.requestUrl?.queryParameter("Category[]"))
            assertEquals(series.title, actual.requestUrl?.queryParameter("Query"))
            assertEquals("2", actual.requestUrl?.queryParameter("is_serial"))
            assertEquals("jacred-fixture", actual.getHeader("X-Api-Key"))
            server.response("""{"Items":[]}""")
            val error = runCatching { adapter.searchBatch(series.title, series) }.exceptionOrNull() as SearchFailure
            assertEquals(SourcePhase.InvalidResponse, error.phase)
        }
    }

    @Test fun torrServerUsesSelectedAddressAndDistinguishesUnavailableContracts() = runBlocking {
        MockWebServer().use { server ->
            val source = ExternalSearchSource.TorrServer
            server.response("""[{"Title":"Open Film","Hash":"$hash","Link":"/fixture.torrent","Size":"2 GCiB",
                "Seed":4,"Peer":1,"CreateDate":"2024-01-01T10:00:00Z","Categories":"Movie"}]""")
            val result = provider(source, server.settings(source)).searchBatch(movie.title, movie).rows.single()
            assertEquals("/server/search/", server.request().requestUrl?.encodedPath)
            assertEquals(hash, result.infoHash)
            assertEquals(MediaType.Movie, result.mediaType)
            assertEquals(2 * TorrentSearchOptions.GIB, result.sizeBytes)
            assertNotNull(result.publishedAt)
            val torznab = ExternalSearchSource.Torznab
            for (status in listOf(400, 404)) {
                server.response("[]", status)
                val error = runCatching { provider(torznab, server.settings(torznab)).searchBatch(movie.title, movie) }
                    .exceptionOrNull() as SearchFailure
                assertEquals(SourcePhase.Unsupported, error.phase)
                assertEquals("/server/torznab/search/", server.request().requestUrl?.encodedPath)
            }
        }
    }

    @Test fun jackettRetainsTorznabQueryAndProvidesLanguageEvidence() = runBlocking {
        MockWebServer().use { server ->
            val source = ExternalSearchSource.Jackett
            server.response("""<rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel><item>
              <title>Open Film</title><link>$magnet</link>
              <torznab:attr name="audio_language" value="eng"/>
              <torznab:attr name="subtitle_language" value="rus"/>
              <torznab:attr name="category" value="2000"/>
              </item></channel></rss>""")
            val row = provider(source, server.settings(source, "jackett-fixture")).searchBatch(movie.title, movie).rows.single()
            assertEquals(setOf("en"), row.providerMetadata.audioLanguages)
            assertEquals(setOf("ru"), row.providerMetadata.subtitleLanguages)
            assertNull(row.seeds)
            val actual = server.request()
            assertEquals("/proxy/api/v2.0/indexers/all/results/torznab/api", actual.requestUrl?.encodedPath)
            assertEquals("2000", actual.requestUrl?.queryParameter("cat"))
        }
    }

    @Test fun uncategorizedJackettSearchUsesBackupAndRespectsCancellation() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { backup ->
                val source = ExternalSearchSource.Jackett
                val initial = primary.settings(source, "primary-fixture")
                val adapter = provider(source, initial.withSearchSource(source, initial.searchSource(source).copy(
                    backupUrl = backup.url("/reserve/").toString(), backupKey = "reserve-fixture")))
                primary.response("{}", 503)
                backup.response("""<rss><channel><item><title>Open Film</title><link>$magnet</link></item></channel></rss>""")
                assertEquals(hash, adapter.searchJackett("Open Film", "All").rows.single().infoHash)
                assertEquals("primary-fixture", primary.request().requestUrl?.queryParameter("apikey"))
                val secondary = backup.request().requestUrl!!
                assertEquals("reserve-fixture", secondary.queryParameter("apikey"))
                assertNull(secondary.queryParameter("cat"))
                assertEquals("Open Film", secondary.queryParameter("q"))

                primary.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
                kotlinx.coroutines.coroutineScope {
                    val lookup = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        adapter.searchJackett("Cancelled", "All")
                    }
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { primary.request() }
                    lookup.cancel()
                    lookup.join()
                }
                assertEquals(1, backup.requestCount)
            }
        }
    }

    @Test fun disabledIncompleteAndInvalidSourcesMakeNoRequests() = runBlocking {
        MockWebServer().use { server ->
            val source = ExternalSearchSource.Prowlarr
            val base = server.settings(source, "test-fixture")
            val config = base.searchSource(source)
            val cases = listOf(config.copy(enabled = false), config.copy(key = ""), config.copy(url = ""))
            for (candidate in cases) {
                val disabled = provider(source, base.withSearchSource(source, candidate))
                assertFalse(disabled.enabled)
                val error = runCatching { disabled.searchBatch(movie.title, movie) }.exceptionOrNull() as SearchFailure
                assertEquals(SourcePhase.Unavailable, error.phase)
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun authenticatedSearchDoesNotForwardCredentialsToRedirectTargets() = runBlocking {
        MockWebServer().use { sourceServer ->
            MockWebServer().use { destination ->
                sourceServer.enqueue(MockResponse().setResponseCode(302).addHeader("Location", destination.url("/other")))
                val source = ExternalSearchSource.Prowlarr
                val adapter = provider(source, sourceServer.settings(source, "redirect-fixture"))
                assertTrue(runCatching { adapter.searchBatch(movie.title, movie) }.isFailure)
                assertEquals("redirect-fixture", sourceServer.request().getHeader("X-Api-Key"))
                assertEquals(0, destination.requestCount)
            }
        }
    }

    @Test fun externalSettingsMigrateAndKeepKeysOutOfPhoneRemoteSnapshots() {
        val saved = Settings(jackettEnabled = true, jackettUrl = "https://jackett.example", jackettKey = "legacy-fixture")
        val edited = SearchSourcesCodec.edit(saved, JSONObject("""{"prowlarr":{"enabled":true,"url":"https://prowlarr.example","key":"provider-fixture"}}"""))
        val source = ExternalSearchSource.Prowlarr
        val public = RemoteJson.settings(edited, 1).getJSONObject("externalSearch")
        assertTrue(public.getJSONObject(source.id).getBoolean("keyConfigured"))
        assertFalse(public.toString().contains("-fixture"))
        val decoded = SearchSourcesCodec.decode(SearchSourcesCodec.settings(edited.externalSearch).toString(),
            SearchSourcesCodec.credentials(edited.externalSearch).toString())
        assertEquals("provider-fixture", decoded[source]?.key)
        assertEquals("legacy-fixture", edited.searchSource(ExternalSearchSource.Jackett).key)
        assertTrue(TorrentSearchSettingsCodec.decode("""{"preferRussian":false}""").preferredTitleLanguages.isEmpty())
    }
}
