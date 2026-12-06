package tv.torrserve.torrentsearch.provider

import tv.torrserve.torrentsearch.model.*
import java.io.IOException

class SearchFailure(val phase: SourcePhase, cause: Throwable? = null) : IOException(cause) {
    companion object {
        fun http(status: Int, cause: Throwable? = null) = SearchFailure(when (status) {
            401 -> SourcePhase.AuthenticationRequired
            403, 429, 451 -> SourcePhase.AccessRestricted
            408, 504 -> SourcePhase.TimedOut
            -1, -2 -> SourcePhase.InvalidResponse
            else -> SourcePhase.Unavailable
        }, cause)
    }
}

/** Network implementation is injected by the host app, without any server dependency. */
interface SearchTransport {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): ByteArray
    suspend fun post(url: String, body: String, contentType: String): ByteArray
}
data class ProviderBatch(val rows: List<TorrentResult>, val issue: SourcePhase? = null)

interface SearchProvider {
    val id: String
    val name: String
    val enabled: Boolean get() = true
    val timeoutMs: Long? get() = null
    suspend fun searchBatch(query: String, target: SearchTarget) = ProviderBatch(search(query, target.type))
    val types: Set<MediaType> get() = MediaType.entries.toSet()
    suspend fun search(query: String, type: MediaType): List<TorrentResult>
    suspend fun resolve(result: TorrentResult): TorrentLink {
        result.magnet?.takeIf { TorrentIdentity.hash(it) != null }?.let { return TorrentLink.Magnet(it) }
        TorrentIdentity.web(result.torrentUrl)?.let { return TorrentLink.FileUrl(it) }
        error("No downloadable torrent link")
    }
}
