package tv.torrframe.features.torrentsearch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import tv.torrframe.core.storage.*
import tv.torrframe.features.search.JackettClient
import tv.torrframe.features.search.JackettSearchProvider
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.*

internal class ExternalSearchProvider(
    val source: ExternalSearchSource,
    private val settings: () -> Settings,
    private val transport: SearchTransport,
    private val jackett: JackettClient,
    private val requiresRunning: suspend () -> Unit = {},
) : SearchProvider {
    override val id = source.id
    override val name = source.title
    override val enabled: Boolean get() = settings().let { it.searchSource(source).let { config ->
        config.enabled && config.configuredFor(source, it.torrServerUrl)
    } }

    override val timeoutMs get() = settings().searchSource(source).timeoutMs

    override suspend fun search(query: String, type: MediaType) = searchBatch(query, SearchTarget(query, type = type)).rows

    override suspend fun searchBatch(query: String, target: SearchTarget): ProviderBatch {
        if (source == ExternalSearchSource.Jackett)
            return searchJackett(query, if (target.type == MediaType.Movie) "Movies" else "TV Shows")
        return useEndpoints { base, key ->
            val request = request(base, query, target)
            parse(get(request, key), base)
        }
    }

    internal suspend fun searchJackett(query: String, category: String): ProviderBatch {
        require(source == ExternalSearchSource.Jackett && category in setOf("All", "Movies", "TV Shows"))
        return useEndpoints { base, key ->
            val config = settings().copy(jackettEnabled = true, jackettUrl = base.toString(), jackettKey = key)
            JackettSearchProvider(jackett) { config }.searchCategory(query, category)
        }
    }

    override suspend fun resolve(result: TorrentResult): TorrentLink {
        val link = super.resolve(result)
        if (link !is TorrentLink.FileUrl || source == ExternalSearchSource.Jackett || source.selectedServer) return link
        val url = SearchSourceSettings.endpoint(link.value.substringBefore('?').substringBefore('#')) ?: return link
        val config = settings().searchSource(source)
        val match = listOf(config.url to config.key, config.backupUrl to config.backupKey).mapNotNull { (address, key) ->
            SearchSourceSettings.endpoint(address)?.takeIf { base ->
                base.scheme == url.scheme && base.host == url.host && base.port == url.port &&
                    url.encodedPath.startsWith(base.encodedPath.trimEnd('/') + "/")
            }?.let { base -> base.encodedPath.length to key }
        }.maxByOrNull { it.first }
        return if (match == null) link else link.copy(headers = headers(match.second))
    }

    suspend fun test() {
        useEndpoints { base, key ->
            if (source == ExternalSearchSource.Jackett) {
                val caps = try { jackett.test(settings().copy(jackettUrl = base.toString(), jackettKey = key)) }
                    catch (e: tv.torrframe.core.network.ServiceFailure) { throw SearchFailure.http(e.status, e) }
                if (!caps.search && !caps.movie && !caps.tv) throw SearchFailure(SourcePhase.Unsupported)
            } else {
                val query = "torrframe-connection-check"
                parse(get(request(base, query, SearchTarget(query)), key), base)
            }
        }
    }

    private suspend fun <T> useEndpoints(block: suspend (HttpUrl, String) -> T): T {
        val current = settings()
        val config = current.searchSource(source)
        if (!config.enabled || !config.configuredFor(source, current.torrServerUrl)) throw SearchFailure(SourcePhase.Unavailable)
        val main = SearchSourceSettings.endpoint(if (source.selectedServer) current.torrServerUrl else config.url)
            ?: throw SearchFailure(SourcePhase.Unavailable)
        val reserve = SearchSourceSettings.endpoint(config.backupUrl)?.takeUnless { it == main }
        val backup = reserve?.takeIf { source.hasRequiredKey(config.backupKey) }
        val timeout = if (backup == null) config.timeoutMs else config.timeoutMs / 2
        val primaryFailure = try {
            return withTimeoutOrNull(timeout) {
                if (source.selectedServer && current.useLocalServer) requiresRunning()
                block(main, config.key)
            } ?: throw SearchFailure(SourcePhase.TimedOut)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { e }
        if (backup == null) throw primaryFailure
        return withTimeoutOrNull(timeout) { block(backup, config.backupKey) } ?: throw SearchFailure(SourcePhase.TimedOut)
    }

    private suspend fun get(url: HttpUrl, key: String): String = try {
        transport.get(url.toString(), headers(key)).toString(Charsets.UTF_8)
    } catch (failure: SearchFailure) {
        val status = (failure.cause as? tv.torrframe.core.network.ServiceFailure)?.status
        if (source.selectedServer && (status in setOf(404, 405, 501) || source == ExternalSearchSource.Torznab && status == 400))
            throw SearchFailure(SourcePhase.Unsupported, failure)
        throw failure
    }

    private fun headers(key: String): Map<String, String> = when {
        key.isBlank() || source.selectedServer -> emptyMap()
        else -> mapOf("X-Api-Key" to key)
    }

    internal fun request(base: HttpUrl, query: String, target: SearchTarget): HttpUrl = base.newBuilder().apply {
        if (base.encodedPath.endsWith('/')) removePathSegment(base.pathSegments.lastIndex)
        val category = if (target.type == MediaType.Movie) "2000" else "5000"
        when (source) {
            ExternalSearchSource.Prowlarr -> {
                addPathSegments("api/v1/search")
                addQueryParameter("query", query)
                addQueryParameter("categories", category)
                addQueryParameter("type", if (target.type == MediaType.Series) "tvsearch" else "search")
            }
            ExternalSearchSource.JacRed -> {
                addPathSegments("api/v2.0/indexers/all/results")
                addQueryParameter("Query", query)
                addQueryParameter("Category[]", category)
                if (target.tmdbId != null) {
                    addQueryParameter("title", target.title)
                    addQueryParameter("title_original", target.originalTitle)
                    target.year?.let { addQueryParameter("year", it.toString()) }
                    addQueryParameter("is_serial", if (target.type == MediaType.Series) "2" else "1")
                }
            }
            ExternalSearchSource.TorrServer, ExternalSearchSource.Torznab -> {
                if (source == ExternalSearchSource.Torznab) addPathSegment("torznab")
                addPathSegments("search/")
                addQueryParameter("query", query)
            }
            ExternalSearchSource.Jackett -> error("Jackett uses Torznab")
        }
    }.build()

    internal fun parse(body: String, base: HttpUrl): ProviderBatch = try {
        val rows = if (source == ExternalSearchSource.JacRed) JSONObject(body).getJSONArray("Results") else JSONArray(body)
        var malformed = 0
        val parsed = (0 until minOf(rows.length(), 300)).mapNotNull { index ->
            val row = rows.optJSONObject(index)
            if (source == ExternalSearchSource.Prowlarr && row?.text("protocol")?.equals("usenet", true) == true)
                return@mapNotNull null
            row?.let { parseRow(it, base) }.also { if (it == null) malformed++ }
        }
        if (malformed > 0 && parsed.isEmpty()) throw SearchFailure(SourcePhase.InvalidResponse)
        ProviderBatch(parsed, SourcePhase.InvalidResponse.takeIf { malformed > 0 })
    } catch (error: SearchFailure) {
        throw error
    } catch (error: Exception) {
        throw SearchFailure(SourcePhase.InvalidResponse, error)
    }

    private fun parseRow(row: JSONObject, base: HttpUrl): TorrentResult? {
        val prowlarr = source == ExternalSearchSource.Prowlarr
        if (prowlarr && !row.text("protocol").equals("torrent", true)) return null
        val jacred = source == ExternalSearchSource.JacRed
        val title = row.text(if (prowlarr) "title" else "Title")
        val link = row.text(if (prowlarr) "downloadUrl" else "Link")
        val magnet = row.text(if (prowlarr) "magnetUrl" else if (jacred) "MagnetUri" else "Magnet")
            .takeIf { TorrentIdentity.hash(it) != null } ?: link.takeIf { TorrentIdentity.hash(it) != null }
        val hash = row.text(if (prowlarr) "infoHash" else "InfoHash").ifBlank { row.text("Hash") }
        val download = link.takeIf { it.isNotBlank() && !it.startsWith("magnet:", true) }
            ?.let { base.resolve(it)?.toString() }?.let(TorrentIdentity::web)
        if (title.isBlank() || (magnet == null && download == null && TorrentIdentity.normalizeHash(hash) == null)) return null
        val tracker = row.text(if (prowlarr) "indexer" else "Tracker").ifBlank { name }
        val date = row.text(when { prowlarr -> "publishDate"; jacred -> "PublishDate"; else -> "CreateDate" })
        val bytes = row.text(if (prowlarr) "size" else "Size").replace("CiB", "iB", ignoreCase = true)
        val category = row.text("Categories")
        val mediaType = when {
            category.endsWith("Movie") -> MediaType.Movie
            category.endsWith("Series") || category == "TVShow" -> MediaType.Series
            else -> null
        }
        val imdb = row.text(if (prowlarr) "imdbId" else if (jacred) "ImdbId" else "IMDBID").let {
            if (it.all(Char::isDigit)) it.trimStart('0').takeIf(String::isNotBlank)?.let { number -> "tt" + number.padStart(7, '0') }
            else it
        }?.takeIf { it.matches(Regex("tt[0-9]{5,12}")) }
        return TorrentResult(id, name, title,
            seeds = row.number(if (prowlarr) "seeders" else if (jacred) "Seeders" else "Seed"),
            peers = row.number(if (prowlarr) "leechers" else if (jacred) "Peers" else "Peer"),
            sizeBytes = bytes.toLongOrNull()?.takeIf { it > 0 } ?: TorrentSize.bytes(bytes),
            sizeText = bytes.takeIf { it.any(Char::isLetter) }, mediaType = mediaType, imdbId = imdb,
            magnet = magnet ?: if (download == null) TorrentIdentity.magnet(hash, title) else null,
            torrentUrl = download, trackers = setOf(tracker), reportedHash = hash,
            publishedAt = runCatching { java.time.OffsetDateTime.parse(date).toInstant().toEpochMilli() }.getOrNull())
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)
    private fun JSONObject.number(key: String) = text(key).toLongOrNull()?.takeIf { it >= 0 }
}
