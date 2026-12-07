package tv.torrframe.features.torrentsearch.data

import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import tv.torrframe.core.network.Http
import tv.torrframe.core.network.ServiceFailure
import tv.torrframe.features.search.TorrentPayload
import tv.torrserve.torrentsearch.model.TorrentIdentity
import tv.torrserve.torrentsearch.provider.SearchTransport
import tv.torrserve.torrentsearch.provider.SearchFailure

class TorrentSearchNetwork(private val http: Http) : SearchTransport {
    private fun request(url: String) = Request.Builder().url(requireNotNull(url.toHttpUrlOrNull()))
        .header("User-Agent","TorrFrame-TorrentSearch/1.0")
    override suspend fun get(url: String, headers: Map<String,String>): ByteArray =
        search(request(url).apply { headers.forEach { (k,v) -> header(k,v) } }.build(),
            protectRedirect = headers.keys.any { it.equals("apikey", true) || it.equals("X-Api-Key", true) })
    override suspend fun post(url: String, body: String, contentType: String): ByteArray =
        search(request(url).post(body.toRequestBody(contentType.toMediaType())).build())

    private suspend fun search(request: Request, protectRedirect: Boolean = false): ByteArray = try {
        http.exchange(request, "TorrentSearch", 3 * 1024 * 1024, manualRedirects = protectRedirect).let {
            if (it.status !in 200..299) throw ServiceFailure("TorrentSearch", it.status)
            it.data
        }
    } catch (e: ServiceFailure) {
        throw SearchFailure.http(e.status, e)
    }

    /** Download only after selection, with the same bounds/redirect rules as the existing importer. */
    suspend fun download(urlString: String, headers: Map<String, String> = emptyMap()): TorrentPayload {
        var url = requireNotNull(urlString.toHttpUrlOrNull())
        repeat(6) { attempt ->
            val request = request(url.toString()).apply { if (attempt == 0) headers.forEach { (key, value) -> header(key, value) } }
            val reply = http.exchange(request.build(),"TorrentSearch",16 * 1024 * 1024,manualRedirects=true)
            if (reply.status in 200..299) {
                val text = reply.data.take(4096).toByteArray().toString(Charsets.UTF_8).trim()
                if (TorrentIdentity.hash(text) != null && text.startsWith("magnet:?",true)) return TorrentPayload.Magnet(text)
                require(reply.data.size >= 16 && reply.data.first() == 'd'.code.toByte()) { "Invalid torrent file" }
                return TorrentPayload.File(reply.data)
            }
            reply.location?.takeIf { it.startsWith("magnet:?",true) && TorrentIdentity.hash(it) != null }?.let { return TorrentPayload.Magnet(it) }
            val next = requireNotNull(reply.location?.let(url::resolve))
            require(!(url.scheme == "https" && next.scheme == "http"))
            url = next
        }
        error("Too many torrent redirects")
    }
}
