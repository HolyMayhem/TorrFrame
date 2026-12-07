package tv.torrframe

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.torrframe.core.models.MediaKind
import tv.torrframe.core.models.Metadata
import tv.torrframe.core.storage.ExternalSearchSource
import tv.torrframe.core.storage.SearchSourceSettings
import tv.torrframe.phoneRemote.api.RemoteCommands
import tv.torrframe.phoneRemote.security.RemoteSession
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class UnifiedSearchBackendTest {
    @Test fun remoteSearchFiltersAndImportsFixtureThroughLocalTorrServer() = runBlocking {
        val graph = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TorrFrameApplication).graph
        graph.ready.await()
        val previous = graph.settings.state.value
        val seriesId = 987654321
        val seasonKey = "tmdb:season:tv:$seriesId:2:${previous.language}:${previous.catalogNetwork.posterLanguage.name}"
        val loopback = InetAddress.getByName("127.0.0.1")
        val torrPort = ServerSocket(0, 1, loopback).use { it.localPort }
        val info = "d6:lengthi12e4:name16:fixture-film.mp412:piece lengthi16384e6:pieces20:" + "0".repeat(20) + "e"
        val raw = "d4:info${info}e".toByteArray()
        val hash = MessageDigest.getInstance("SHA-1").digest(info.toByteArray()).joinToString("") { "%02x".format(it) }
        ServerSocket(0, 4, loopback).use { fixture ->
            val base = "http://127.0.0.1:${fixture.localPort}"
            val rows = """[{"title":"Open Film 1080p WEB-DL LostFilm","protocol":"torrent","seeders":5,
                "downloadUrl":"$base/fixture.torrent","infoHash":"$hash","size":12}]""".toByteArray()
            val large = org.json.JSONArray((1..245).map { index ->
                JSONObject().put("title", "Open Batch 1080p WEB-DL").put("protocol", "torrent")
                    .put("seeders", index).put("size", 12)
                    .put("magnetUrl", "magnet:?xt=urn:btih:" + index.toString(16).padStart(40, '0'))
            }).toString().toByteArray()
            val largeRequests = java.util.concurrent.atomic.AtomicInteger()
            val worker = thread(isDaemon = true, name = "search-fixture") {
                while (!fixture.isClosed) try {
                    fixture.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        val line = input.readLine().orEmpty()
                        while (!input.readLine().isNullOrEmpty()) { }
                        val body = when {
                            line.contains("/fixture.torrent") -> raw
                            line.contains("Open%20Batch") || line.contains("Open+Batch") -> {
                                largeRequests.incrementAndGet()
                                large
                            }
                            else -> rows
                        }
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(body)
                            flush()
                        }
                    }
                } catch (_: java.io.IOException) { }
            }
            try {
                graph.settings.update {
                    it.copy(jackettEnabled = false, localServerPaused = false, lanAccess = false, startOnBoot = false,
                        torrentSearch = it.torrentSearch.copy(enabledProviders = emptySet(), resolutions = emptySet(), formats = emptySet(),
                            minBytes = 0, maxBytes = 0, minSeeds = 0, hideZeroSeeds = false),
                        externalSearch = mapOf(ExternalSearchSource.Prowlarr to SearchSourceSettings(true, base, "test-fixture")))
                }
                graph.serverActions.connect("http://127.0.0.1:$torrPort", true, torrPort)
                val remote = RemoteCommands(graph)
                val session = RemoteSession("test", "hash", "csrf", "Fixture", 0, System.currentTimeMillis() + 60_000)
                val progress = mutableListOf<JSONObject>()
                val page = withTimeout(20_000) {
                    remote.execute(session, "search", JSONObject().put("source", "all").put("query", "Open Film")
                        .put("filter", "Movies"), progress::add)
                }
                assertTrue(progress.isNotEmpty())
                assertEquals(1, page.getInt("total"))
                assertEquals("Prowlarr", page.getJSONArray("sources").getJSONObject(0).getString("name"))
                val args = JSONObject().put("viewId", page.getString("viewId"))
                    .put("facets", JSONObject("""{"Resolution":["2160p"]}"""))
                val hidden = remote.execute(session, "search.view", args)
                assertEquals(1, hidden.getInt("hiddenByFilters"))
                assertEquals(0, hidden.getJSONArray("items").length())
                var accumulated = remote.execute(session, "search", JSONObject().put("source", "all")
                    .put("query", "Open Batch").put("filter", "Movies"))
                assertEquals(245, accumulated.getInt("total"))
                val requestsBeforePaging = largeRequests.get()
                val uniqueHandles = linkedSetOf<String>()
                val pagingArgs = JSONObject().put("viewId", accumulated.getString("viewId")).put("version", accumulated.getInt("version"))
                while (true) {
                    val items = accumulated.getJSONArray("items")
                    assertTrue(items.length() <= 60)
                    for (index in 0 until items.length()) assertTrue(uniqueHandles.add(items.getJSONObject(index).getString("handle")))
                    if (accumulated.isNull("nextOffset")) break
                    accumulated = remote.execute(session, "search.view", pagingArgs.put("offset", accumulated.getInt("nextOffset")))
                }
                assertEquals(245, uniqueHandles.size)
                assertEquals(requestsBeforePaging, largeRequests.get())

                val row = page.getJSONArray("items").getJSONObject(0)
                val added = remote.execute(session, "library.add", JSONObject().put("handle", row.getString("handle")))
                assertEquals(hash, added.getString("hash"))
                val files = graph.library.files(hash)
                assertEquals("fixture-film.mp4", files.single().path.substringAfterLast('/'))

                graph.store.metadata(hash, Metadata("TMDB", seriesId.toString(), "Open Series", "Open Series", 2024, MediaKind.Tv))
                graph.catalogCache.write(seasonKey, """
                    {"season_number":2,"poster_path":"/season.jpg",
                     "episodes":[{"season_number":2,"episode_number":1,"name":"Fixture episode","still_path":"/episode.jpg","runtime":42}]}
                """.trimIndent(), 60_000, 60_000)
                val season = remote.execute(session, "library.season", JSONObject().put("hash", hash).put("number", 2))
                assertTrue(season.getString("poster").endsWith("/season.jpg"))
                val episode = season.getJSONObject("episodes").getJSONObject("1")
                assertTrue(episode.getString("still").endsWith("/episode.jpg"))
                assertEquals(42, episode.getInt("runtime"))
            } finally {
                runCatching { graph.api.remove(hash) }
                graph.store.remove(hash)
                graph.catalogCache.remove(seasonKey)
                graph.server.changeConnection { graph.settings.save(previous) }
                fixture.close()
                worker.join(1_000)
            }
        }
    }
}
