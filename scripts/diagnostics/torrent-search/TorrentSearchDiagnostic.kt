package diagnostics

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Test
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.model.MediaType
import tv.torrserve.torrentsearch.provider.*
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

private data class Trace(val scenario: String, val provider: String, val query: String) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Trace>
}

class TorrentSearchDiagnostic {
    private val output = File(System.getProperty("diagnostics.output"))
    private val eventFile = File(output, "observations.jsonl")
    private val bodyIndex = AtomicInteger()

    @Synchronized private fun record(kind: String, vararg fields: Pair<String, Any?>) {
        eventFile.appendText(JSONObject(mapOf("event" to kind) + fields).toString() + "\n")
    }

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequests = 8; maxRequestsPerHost = 4 })
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS).build()

    private val network = object : SearchTransport {
        override suspend fun get(url: String, headers: Map<String, String>) = send(
            Request.Builder().url(url).apply { headers.forEach { (key, value) -> header(key, value) } })
        override suspend fun post(url: String, body: String, contentType: String) = send(
            Request.Builder().url(url).post(body.toRequestBody(contentType.toMediaType())), body)

        private suspend fun send(builder: Request.Builder, posted: String? = null): ByteArray {
            val trace = requireNotNull(coroutineContext[Trace])
            val request = builder.header("User-Agent", "TorrFrame-TorrentSearch/1.0").build()
            val started = System.nanoTime()
            val id = bodyIndex.incrementAndGet()
            record("request", "id" to id, "scenario" to trace.scenario, "provider" to trace.provider,
                "query" to trace.query, "url" to request.url.toString(), "method" to request.method, "body" to posted,
                "requestContentType" to request.body?.contentType()?.toString(),
                "layoutCookie" to (request.header("Cookie") == "layout=def_wlinks"))
            return suspendCancellableCoroutine { continuation ->
                val call = http.newCall(request)
                val finished = AtomicBoolean()
                fun result(vararg fields: Pair<String, Any?>) {
                    if (finished.compareAndSet(false, true)) record("response", "id" to id,
                        "ms" to (System.nanoTime() - started) / 1_000_000, *fields)
                }
                continuation.invokeOnCancellation { call.cancel(); result("error" to "cancelled at source deadline") }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        result("error" to e.javaClass.simpleName, "message" to e.message?.take(160))
                        continuation.resumeWith(Result.failure(e))
                    }
                    override fun onResponse(call: Call, response: Response) {
                        val outcome = runCatching {
                            response.use { r ->
                                val data = r.body.byteStream().readNBytes(3 * 1024 * 1024 + 1)
                                val networkMs = (System.nanoTime() - started) / 1_000_000
                                val tooLarge = data.size > 3 * 1024 * 1024
                                val location = generateSequence(r) { it.priorResponse }.toList().asReversed().map {
                                    "${it.code} ${it.request.method} ${it.request.url.scheme}://${it.request.url.host}${it.request.url.encodedPath}"
                                }
                                val facts = inspect(trace.provider, data, r.request.url.toString())
                                result("http" to r.code, "networkMs" to networkMs, "contentType" to r.header("Content-Type"), "bytes" to data.size,
                                    "chain" to JSONArray(location), "response" to facts, "overLimit" to tooLarge)
                                if (!r.isSuccessful) throw SearchFailure.http(r.code)
                                if (tooLarge) throw SearchFailure.http(-1)
                                data
                            }
                        }
                        if (outcome.isFailure) result("error" to outcome.exceptionOrNull()?.javaClass?.simpleName)
                        continuation.resumeWith(outcome)
                    }
                })
            }
        }
    }

    private fun inspect(provider: String, bytes: ByteArray, url: String): JSONObject {
        val text = bytes.toString(Charsets.UTF_8).trimStart()
        if (text.startsWith("{") || text.startsWith("[")) return runCatching {
            val root = if (text.startsWith("{")) JSONObject(text) else null
            val rows = when (provider) {
                "torrentscsv" -> root?.optJSONArray("torrents")
                "knaben" -> root?.optJSONArray("hits")
                "ytsmx" -> root?.optJSONObject("data")?.optJSONArray("movies")
                else -> if (root == null) JSONArray(text) else null
            }
            val objects = (0 until (rows?.length() ?: 0)).mapNotNull { rows?.optJSONObject(it) }
            val releases = if (provider == "ytsmx") objects.flatMap { movie ->
                val torrents = movie.optJSONArray("torrents") ?: JSONArray()
                (0 until torrents.length()).mapNotNull { torrents.optJSONObject(it) }
            } else objects
            fun hashField(row: JSONObject) = when (provider) {
                "torrentscsv" -> row.optString("infohash")
                "thepiratebay" -> row.optString("info_hash")
                else -> row.optString("hash")
            }
            val validMagnet = releases.count {
                if (provider == "knaben") TorrentIdentity.hash(it.optString("magnetUrl")) != null
                else TorrentIdentity.magnet(hashField(it)) != null
            }
            JSONObject().put("kind", "json")
                .put("rows", if (provider == "ytsmx" && root?.optJSONObject("data") != null) releases.size else rows?.length() ?: JSONObject.NULL)
                .put("validMagnetInputs", validMagnet)
                .put("knabenWithoutMagnetWithUrl", if (provider == "knaben") releases.count {
                    TorrentIdentity.hash(it.optString("magnetUrl")) == null &&
                        listOf("link", "details").any { key -> TorrentIdentity.web(it.optString(key)) != null }
                } else JSONObject.NULL)
                .put("movieCount", root?.optJSONObject("data")?.opt("movie_count") ?: JSONObject.NULL)
                .put("keys", JSONArray((root?.keys() ?: objects.firstOrNull()?.keys())?.asSequence()?.take(16)?.toList().orEmpty()))
                .put("rowKeys", JSONArray(objects.firstOrNull()?.keys()?.asSequence()?.take(20)?.toList().orEmpty()))
                .put("sentinel", objects.count { it.optString("name") == "No results returned" })
                .put("categories", JSONArray(objects.mapNotNull { it.opt("category")?.toString()?.take(90) }.distinct().take(12)))
                .put("errorField", root?.has("error") ?: false)
        }.getOrElse { JSONObject().put("kind", "invalid-json") }
        val doc = Jsoup.parse(bytes.inputStream(), null, url)
        val table = when (provider) {
            "rutorinfo" -> "div#index > table > tbody > tr"
            "nonameclub" -> "table.forumline.tablesorter > tbody > tr"
            "nyaasi", "1337x" -> "table.torrent-list > tbody > tr,table.table-list > tbody > tr"
            "eztvx" -> "table:last-of-type > tbody > tr"
            else -> "tr"
        }
        val inTable = doc.select(table).toSet()
        val candidateRows = doc.select("a[href^=magnet:],a[href*=download.php],a[href$=.torrent],a[href*=/torrent/],a[href*=viewtopic.php?t=]")
            .mapNotNull { it.closest("tr") }.distinct()
        val links = doc.select("a[href^=magnet:]")
        val snippet = doc.body().text()
        val notices = Regex("(?iu)just a moment|attention required|access denied|request blocked|bad gateway|forbidden|service unavailable|no results(?: found| returned)?|нет результатов|ничего не найдено|войдите|авторизаци[яию]|sign in|log ?in|captcha")
            .findAll(doc.title() + " " + snippet).map { it.value }.take(12).distinct().toList()
        return JSONObject().put("kind", if (text.startsWith("<")) "html" else "text")
            .put("title", doc.title().take(140)).put("firstText", snippet.take(140))
            .put("rows", candidateRows.count { it in inTable }).put("tableRows", inTable.size).put("magnetHrefs", links.size)
            .put("candidateRowsOutsideTable", candidateRows.count { it !in inTable })
            .put("rutorResultMessage", doc.selectFirst("div#index")?.text()?.take(120))
            .put("invalidMagnetHrefs", links.count { TorrentIdentity.hash(it.attr("href")) == null })
            .put("passwordFields", doc.select("input[type=password]").size).put("notices", JSONArray(notices))
            .put("nnmCategories", JSONArray(doc.select("option[value=216],option[value=768],option[value=1338],option[value=1339],option[value=232]")
                .map { it.attr("value") + " " + it.text() }))
            .put("categoryOptions", JSONArray(doc.select("select[name=c] option, select[name=f] option, select[name=\"f[]\"] option")
                .take(24).map { it.attr("value") + " " + it.text().take(80) }))
    }

    @Test fun liveSearch() = runBlocking {
        output.mkdirs(); eventFile.writeText("")
        val targets = listOf(
            Triple("bunny", SearchTarget("Большой Бак Банни", "Big Buck Bunny", 2008), null),
            Triple("bunny-ru", SearchTarget("Биг Бак Банни"), setOf("nonameclub")),
            Triple("pioneer", SearchTarget("Пионер Один", "Pioneer One", 2010, MediaType.Series),
                setOf("torrentscsv", "knaben", "thepiratebay", "eztvx")),
        )
        for ((scenario, target, providers) in targets) {
            val batches = java.util.concurrent.ConcurrentLinkedQueue<TorrentResult>()
            val wrapped = builtinProviders(network).map { upstream ->
                object : SearchProvider by upstream {
                    override suspend fun search(query: String, type: MediaType) = withContext(Trace(scenario, id, query)) {
                        try {
                            upstream.search(query, type).also { rows ->
                                batches.addAll(rows)
                                record("parsed", "scenario" to scenario, "provider" to id, "query" to query, "rows" to rows.size)
                            }
                        } catch (e: Exception) {
                            record("parserOrTransportError", "scenario" to scenario, "provider" to id,
                                "query" to query, "error" to e.javaClass.simpleName, "message" to e.message?.take(180))
                            throw e
                        }
                    }
                }
            }
            record("scenario", "name" to scenario, "type" to target.type.name, "queries" to JSONArray(target.queries()),
                "original" to JSONArray(target.queries(SearchTitleMode.Original)), "russian" to JSONArray(target.queries(SearchTitleMode.Russian)))
            val snapshot = TorrentSearchEngine(wrapped).search(target, TorrentSearchOptions(enabledProviders = providers)).last()
            val finalKeys = snapshot.results.mapTo(hashSetOf()) { it.key }
            for (provider in wrapped) {
                val status = snapshot.sources.find { it.id == provider.id }
                val rows = batches.filter { it.providerId == provider.id }
                val final = snapshot.results.count { provider.name in it.trackers }
                val valid = rows.filter { it.title.isNotBlank() && (it.infoHash != null || TorrentIdentity.web(it.torrentUrl) != null || TorrentIdentity.web(it.detailsUrl) != null) }
                val unique = valid.distinctBy { it.key }
                record("provider", "scenario" to scenario, "provider" to provider.id, "phase" to (status?.phase?.name ?: "notRequested"),
                    "parsed" to rows.size, "accepted" to (status?.count ?: 0), "unique" to unique.size, "finalWithProvenance" to final,
                    "acceptedExamples" to JSONArray(unique.filter { it.key in finalKeys }.take(3).map { it.title }),
                    "rejectedExamples" to JSONArray(unique.filter { it.key !in finalKeys }.take(3).map { it.title }),
                    "magnet" to unique.count { it.infoHash != null }, "urlOnly" to unique.count { it.infoHash == null },
                    "unknownSeeds" to unique.count { it.seeds == null }, "zeroSeeds" to unique.count { it.seeds == 0L },
                    "unknownSize" to unique.count { it.sizeBytes == null && TorrentSize.bytes(it.sizeText) == null },
                    "unknownQuality" to unique.count { it.quality.isBlank() },
                    "minSeedsFive" to unique.count(TorrentSearchOptions(minSeeds = 5)::accepts),
                    "hideZero" to unique.count(TorrentSearchOptions(hideZeroSeeds = true)::accepts),
                    "only1080p" to unique.count(TorrentSearchOptions(resolutions = setOf("1080p"))::accepts),
                    "sizeAtLeast100MiB" to unique.count(TorrentSearchOptions(minBytes = 100L * 1024 * 1024)::accepts))
            }
            record("total", "scenario" to scenario, "final" to snapshot.results.size,
                "minSeedsFive" to snapshot.results.count(TorrentSearchOptions(minSeeds = 5)::accepts),
                "hideZero" to snapshot.results.count(TorrentSearchOptions(hideZeroSeeds = true)::accepts),
                "only1080p" to snapshot.results.count(TorrentSearchOptions(resolutions = setOf("1080p"))::accepts),
                "sizeAtLeast100MiB" to snapshot.results.count(TorrentSearchOptions(minBytes = 100L * 1024 * 1024)::accepts))
        }
    }

    @Test fun controlledCases() = runTest {
        File(output, "fixtures.txt").apply { parentFile.mkdirs(); writeText("") }
        fun note(text: String) = File(output, "fixtures.txt").appendText(text + "\n")
        val empty200 = """<html><title>Sign in</title><body><form><input type="password"></form></body></html>""".toByteArray()
        val fixture = object : SearchTransport {
            override suspend fun get(url: String, headers: Map<String, String>) = empty200
            override suspend fun post(url: String, body: String, contentType: String) = empty200
        }
        val htmlAdapters = builtinProviders(fixture).filter { it.id in setOf("rutorinfo", "nyaasi", "eztvx", "1337x", "nonameclub") }
        for (provider in htmlAdapters) {
            val target = SearchTarget("Pioneer One", year = 2010, type = if (provider.id == "eztvx") MediaType.Series else MediaType.Movie)
            val snapshot = TorrentSearchEngine(listOf(provider), dispatcher = StandardTestDispatcher(testScheduler)).search(target).last()
            check(snapshot.sources.single().phase == SourcePhase.AuthenticationRequired && snapshot.results.isEmpty())
            note("${provider.id}: synthetic HTTP 200 login -> AuthenticationRequired, 0")
        }

        val target = SearchTarget("Большой Бак Банни", "Big Buck Bunny", 2008)
        val row = TorrentResult("test", "Fixture", "Big Buck Bunny", magnet = TorrentIdentity.magnet("a".repeat(40)))
        suspend fun test(name: String, behavior: suspend (Int) -> List<TorrentResult>, expected: SourcePhase, count: Int, attempts: Int,
            options: TorrentSearchOptions = TorrentSearchOptions(sourceTimeoutMs = 5_000)) {
            var invoked = 0
            val provider = object : SearchProvider {
                override val id = "test"
                override val name = "Fixture"
                override suspend fun search(query: String, type: MediaType) = behavior(++invoked)
            }
            val result = TorrentSearchEngine(listOf(provider), dispatcher = StandardTestDispatcher(testScheduler)).search(target, options).last()
            check(result.sources.single().phase == expected && result.results.size == count && invoked == attempts)
            note("$name: $expected, attempts=$invoked, accepted=${result.sources.single().count}, final=${result.results.size}")
        }
        test("first request fails", { if (it == 1) error("fixture") else listOf(row) }, SourcePhase.Partial, 1, 4)
        test("HTTP 403 stops fallback", { throw SearchFailure.http(403) }, SourcePhase.AccessRestricted, 0, 1)
        test("second request fails", { if (it == 2) error("fixture") else listOf(row) }, SourcePhase.Partial, 1, 4)
        test("first request times out", { if (it == 1) delay(5_001); listOf(row) }, SourcePhase.Partial, 1, 4)
        test("shared deadline", { delay(if (it == 1) 1_000 else 3_000); listOf(row) }, SourcePhase.Partial, 1, 3)
        test("duplicates", { listOf(row) }, SourcePhase.Complete, 1, 4)
        test("minimum seeds rejects unknown", { listOf(row) }, SourcePhase.Complete, 0, 4,
            TorrentSearchOptions(minSeeds = 5))
        test("minimum size rejects unknown", { listOf(row) }, SourcePhase.Complete, 0, 4,
            TorrentSearchOptions(minBytes = 1))
        test("resolution rejects unlabelled file", { listOf(row) }, SourcePhase.Complete, 0, 4,
            TorrentSearchOptions(resolutions = setOf("1080p")))
        test("bad magnet and no fallback URL", { listOf(row.copy(magnet = "magnet:?xt=bad")) }, SourcePhase.InvalidResponse, 0, 4)
        val knaben = KnabenProvider(fixture)
        val urlOnly = """{"hits":[{"title":"Big Buck Bunny","magnetUrl":null,"details":"https://example.test/release"}]}"""
        check(knaben.parse(urlOnly.toByteArray()).isEmpty())
        note("Knaben: documented select with null magnet and details URL -> raw=1, parsed=0")
        val unicode = SearchTarget("L'Arrive\u0301e", "L'Arrivée", 1896)
        check(unicode.queries() == listOf("L'Arrivée", "L'Arrivee", "L'Arrivée 1896"))
        note("year, locale & normalization: ${target.queries()} ; ${unicode.queries().map(TorrentIdentity::encode)}")
    }
}
