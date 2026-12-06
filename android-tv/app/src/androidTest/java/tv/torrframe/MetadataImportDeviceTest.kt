package tv.torrframe

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.torrframe.core.database.LibraryStore
import tv.torrframe.core.models.*
import tv.torrframe.core.network.Http
import tv.torrframe.core.server.ServerController
import tv.torrframe.core.server.TorrServerApi
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.SettingsStore
import tv.torrframe.features.library.LibraryRepository
import tv.torrframe.features.metadata.*
import tv.torrframe.features.search.JackettClient
import tv.torrframe.features.search.TorrentPayload

@RunWith(AndroidJUnit4::class)
class MetadataImportDeviceTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TorrFrameApplication

    @Test fun difficultManualImportsUseTheProductionParserResolverAndLibrary() = runBlocking {
        val dune = listOf(movie("dune84", "Dune", 1984, "Дюна"), movie("dune21", "Dune", 2021, "Дюна"),
            movie("dune2", "Dune Part Two", 2024, "Дюна Часть вторая"))
        val it = listOf(movie("it17", "It", 2017, "Оно"), movie("it19", "It Chapter Two", 2019, "Оно 2"),
            series("it90", "It", 1990, "Оно"))
        val thing = listOf(movie("thing82", "The Thing", 1982, "Нечто"), movie("thing11", "The Thing", 2011, "Нечто"),
            movie("thing51", "The Thing from Another World", 1951))
        val crash = listOf(movie("crash96", "Crash", 1996), movie("crash04", "Crash", 2004))
        val ring = listOf(movie("ring02", "The Ring", 2002, "Звонок"), movie("ringu98", "Ringu", 1998, "Звонок"),
            movie("rings17", "Rings", 2017))
        val aliens = listOf(movie("alien79", "Alien", 1979, "Чужой"), movie("aliens86", "Aliens", 1986, "Чужие"),
            movie("alien3", "Alien 3", 1992))
        val from = listOf(series("from22", "From", 2022, "Извне"),
            series("belfast", "How to Get to Heaven from Belfast", 2026),
            series("war", "World War II: From the Frontlines", 2023),
            series("enchantimals", "Enchantimals: Tales from Everwilde", 2018))
        val office = listOf(series("office01", "The Office", 2001), series("office05", "The Office", 2005))
        val extra = listOf(movie("1917", "1917", 2019), movie("1984", "1984", 1984, "Nineteen Eighty-Four"),
            movie("amelie", "Amélie", 2001, "Le Fabuleux Destin d’Amélie Poulain"),
            movie("oldboy", "Oldboy", 2003, "Олдбой"), movie("oldboy13", "Oldboy", 2013),
            movie("parasite", "Parasite", 2019, "Паразиты", "Gisaengchung"),
            movie("parasite82", "Parasite", 1982), movie("solar72", "Солярис", 1972, "Solaris"),
            movie("solar02", "Solaris", 2002), movie("arrival", "Arrival", 2016, "Прибытие"),
            movie("thearrival", "The Arrival", 1996), movie("fly86", "The Fly", 1986, "Муха"),
            movie("fly58", "The Fly", 1958), movie("pulse01", "Pulse", 2001, "Kairo"),
            movie("pulse06", "Pulse", 2006), movie("her", "Her", 2013), movie("herself", "Herself", 2020))
        val cases = listOf(
            Case("Dune.1984.1080p", "dune84", dune), Case("Дюна.2021.2160p", "dune21", dune),
            Case("Dune.Part.Two.2024.WEB-DL", "dune2", dune), Case("Dune.1080p", null, dune),
            Case("Dune.2020.1080p", null, dune), Case("It.2017.1080p", "it17", it),
            Case("Оно (2017) 1080p", "it17", it), Case("It.Chapter.Two.2019.1080p", "it19", it),
            Case("It.1080p", null, it), Case("It.S01E01.1990.1080p", "it90", it),
            Case("The.Thing.1982.1080p", "thing82", thing), Case("Нечто (2011) WEB-DL", "thing11", thing),
            Case("The Thing from Another World (1951)", "thing51", thing), Case("The Thing 1080p", null, thing),
            Case("Crash.1996.720p", "crash96", crash), Case("Crash.2004.1080p", "crash04", crash),
            Case("Crash.BDRip", null, crash), Case("Ringu.1998.1080p", "ringu98", ring),
            Case("Звонок.2002.1080p", "ring02", ring), Case("Звонок.720p", null, ring),
            Case("Alien.1979.1080p", "alien79", aliens), Case("Aliens.1986.1080p", "aliens86", aliens),
            Case("Alien.3.1992.1080p", "alien3", aliens), Case("Alien.1080p", null, aliens.drop(1)),
            Case("Извне / From [S02] (2023) WEB-DL", "from22", from),
            Case("From.S03.COMPLETE.1080p", "from22", from), Case("From.2026.S04E01.WEB-DL", "from22", from),
            Case("From.S03.1080p", null, from.drop(1)), Case("The.Office.2005.S02E01", null, office),
            Case("The.Office.1080p", null, office), Case("1917.2019.1080p", "1917", extra),
            Case("Nineteen.Eighty-Four.1984", "1984", extra), Case("Amelie.2001.1080p", "amelie", extra),
            Case("Oldboy.2003.1080p", "oldboy", extra), Case("Oldboy.1080p", null, extra),
            Case("Gisaengchung.2019.1080p", "parasite", extra), Case("Parasite.1080p", null, extra),
            Case("Солярис.1972.1080p", "solar72", extra), Case("Solaris.2002.1080p", "solar02", extra),
            Case("Arrival.2016.1080p", "arrival", extra), Case("The.Arrival.1996.1080p", "thearrival", extra),
            Case("Муха.1986.1080p", "fly86", extra), Case("Pulse.2006.1080p", "pulse06", extra),
            Case("Kairo.2001.1080p", "pulse01", extra), Case("Her.2013.1080p", "her", extra),
            Case("Her.1080p", null, extra.filter { it.value.id == "herself" }),
            Case("Unlabelled.release.1080p", null, extra),
            Case("The.Signal.2024.1080p", null, listOf(movie("signal-movie", "The Signal", 2024),
                series("signal-tv", "The Signal", 2024))),
            Case("The.Signal.2024.S01E03.1080p", "signal-tv", listOf(movie("signal-movie", "The Signal", 2024),
                series("signal-tv", "The Signal", 2024)))
        )
        withHarness { harness ->
            var matched = 0
            var unresolved = 0
            val mistakes = mutableListOf<String>()
            for ((index, case) in cases.withIndex()) {
                harness.store.clearCache()
                harness.options = case.options
                val hash = (index + 1).toString(16).padStart(40, '0')
                harness.seed(hash, case.release)
                assertEquals(hash, harness.repository.addMagnet(magnet(hash)))
                harness.waitForEnrichment()
                val saved = requireNotNull(harness.store.item(hash))
                val actual = saved.metadata?.id
                when {
                    actual != case.expected -> mistakes += "${case.release}: expected ${case.expected}, received $actual"
                    actual == null -> {
                        assertEquals(case.release, saved.title)
                        unresolved++
                    }
                    else -> matched++
                }
                Log.i(TAG, "${case.release} | expected=${case.expected ?: "unresolved"} | actual=${actual ?: "unresolved"}")
            }
            Log.i(TAG, "manual_import_summary total=${cases.size} correct=$matched unresolved=$unresolved errors=${mistakes.size}")
            assertTrue(mistakes.joinToString("\n"), mistakes.isEmpty())
        }
    }

    @Test fun catalogReimportRepairsFourLegacySeasonsAndPreservesManualChoicesAndHistory() = runBlocking {
        val catalog = Metadata("TMDB", "1234", "Извне", "From", 2022, MediaKind.Tv, poster = "season-show-poster")
        withHarness { harness ->
            val hashes = (1..4).map { season ->
                val hash = (season + 100).toString(16).padStart(40, '0')
                val release = "From.S0$season"
                val torrent = harness.seed(hash, release)
                harness.store.put(torrent, server = harness.address)
                harness.store.metadata(hash, catalog.copy(provider = "Kinopoisk", id = "legacy-$season"),
                    binding = MetadataBinding.Automatic)
                harness.store.checkpoint(hash, 1, season * 1000L, 10_000L)
                val stale = requireNotNull(harness.store.metadataTicket(hash, automatic = true))
                assertEquals(hash, harness.repository.add(TorrentPayload.Magnet(magnet(hash)), release, hash,
                    source = if (season % 2 == 0) "Jackett" else "TorrentSearch", catalogMetadata = catalog))
                assertFalse(harness.store.metadata(hash, catalog.copy(id = "stale"), stale, MetadataBinding.Automatic))
                assertEquals(MetadataBinding.Catalog, harness.store.item(hash)?.metadataBinding)
                assertNull(harness.store.metadataTicket(hash, automatic = true))
                assertEquals(season * 1000L, harness.store.progress(hash, 1))
                hash
            }
            assertTrue(harness.repository.refreshMetadata(hashes.first(), force = true))
            harness.repository.sync()
            harness.reopen().use { reopened ->
                val group = reopened.listOn(harness.address).groupedLibrary().single()
                assertEquals(catalog, group.metadata)
                assertEquals(hashes.toSet(), group.torrentHashes.toSet())
                assertEquals(4, group.files.size)
                assertEquals(4000L, reopened.progress(hashes.last(), 1))
            }

            val edited = catalog.copy(id = "user-selection")
            assertTrue(harness.store.metadata(hashes.last(), edited))
            assertEquals(hashes.last(), harness.repository.add(TorrentPayload.Magnet(magnet(hashes.last())),
                "From.S04", hashes.last(), source = "Jackett", catalogMetadata = catalog))
            harness.reopen().use { reopened ->
                assertEquals(edited, reopened.item(hashes.last())?.metadata)
                assertEquals(MetadataBinding.Manual, reopened.item(hashes.last())?.metadataBinding)
                assertNull(reopened.metadataTicket(hashes.last(), automatic = true))
            }
        }
    }

    private data class Case(val release: String, val expected: String?, val options: List<MetadataMatch>)
    private fun movie(id: String, title: String, year: Int, vararg aliases: String) =
        MetadataMatch(Metadata("TMDB", id, title, title, year, MediaKind.Movie), aliases = aliases.toList())
    private fun series(id: String, title: String, year: Int, vararg aliases: String) =
        MetadataMatch(Metadata("TMDB", id, title, title, year, MediaKind.Tv), aliases = aliases.toList())
    private fun magnet(hash: String) = "magnet:?xt=urn:btih:$hash"

    private suspend fun withHarness(block: suspend (ImportHarness) -> Unit) {
        val name = "metadata-import-${UUID.randomUUID()}"
        val sandbox = object : ContextWrapper(app) {
            override fun getSharedPreferences(pref: String, mode: Int) = app.getSharedPreferences("$name-$pref", mode)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = LibraryStore(sandbox, "$name.sqlite")
        try {
            val harness = ImportHarness(sandbox, name, scope, store)
            harness.prepare()
            block(harness)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
            store.close()
            app.deleteDatabase("$name.sqlite")
            app.deleteSharedPreferences("$name-settings")
        }
    }

    private class ImportHarness(private val context: Context, private val name: String,
        private val scope: CoroutineScope, val store: LibraryStore) {
        val address = "http://127.0.0.1:18746"
        @Volatile var options = emptyList<MetadataMatch>()
        private val fixtures = ConcurrentHashMap<String, JSONObject>()
        private val active = ConcurrentHashMap<String, JSONObject>()
        private val http = Http(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = if (request.url.encodedPath == "/echo") "MatriX.0-fixture" else {
                val body = Buffer()
                request.body?.writeTo(body)
                val json = JSONObject(body.readUtf8())
                when (json.getString("action")) {
                    "add" -> {
                        val hash = json.getString("link").substringAfter("magnet:?xt=urn:btih:")
                        requireNotNull(fixtures[hash]).also { active[hash] = it }.toString()
                    }
                    "list" -> JSONArray(active.values.toList()).toString()
                    else -> error("Unexpected TorrServer action")
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toResponseBody()).build()
        }.build())
        private val api = TorrServerApi(http) { address }
        private val settings = SettingsStore(context)
        private val server = ServerController(context, api, scope, settings) {
            (context.applicationContext as TorrFrameApplication).graph.performance.current()
        }
        val repository = LibraryRepository(store, api, server, JackettClient(http), MetadataResolver(object : MetadataSource {
            override suspend fun search(p: ParsedName, s: Settings, provider: String) =
                if (provider == "TMDB") options else emptyList()
            override suspend fun details(match: MetadataMatch, s: Settings) = match.value
        }, store), settings, scope)

        suspend fun prepare() = settings.save(Settings(useLocalServer = false, torrServerUrl = address,
            metadataOrder = listOf("TMDB", "Kinopoisk", "OMDb")))

        fun seed(hash: String, title: String): Torrent {
            val json = JSONObject().put("hash", hash).put("title", title).put("file_stats",
                JSONArray().put(JSONObject().put("id", 1).put("path", "$title.mkv").put("length", 100_000)))
            fixtures[hash] = json
            active[hash] = json
            return json.torrent()
        }

        suspend fun waitForEnrichment() = withTimeout(15_000) {
            scope.coroutineContext[Job]!!.children.toList().joinAll()
        }
        fun reopen() = LibraryStore(context, "$name.sqlite")
    }

    private companion object { const val TAG = "MetadataImportFixture" }
}
