package tv.torrframe.features.torrentsearch.data

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tv.torrframe.AppGraph
import tv.torrframe.R
import tv.torrframe.core.models.Metadata
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.core.server.ApplicationActionFailure
import tv.torrframe.features.player.preferredVideo
import tv.torrframe.features.search.TorrentPayload
import tv.torrframe.features.search.JackettSearchProvider
import tv.torrframe.features.search.jackettResult
import tv.torrserve.torrentsearch.model.*

interface TorrentSearchActions {
    suspend fun add(row: TorrentResult): String
    suspend fun add(row: TorrentResult, catalogMetadata: Metadata?): String = add(row)
    suspend fun files(hash: String): List<TorrentFile>
    suspend fun preferred(hash: String, files: List<TorrentFile>): TorrentFile? = files.singleOrNull()
}
class AppTorrentSearchActions(private val graph: AppGraph,
    private val engine: tv.torrserve.torrentsearch.engine.TorrentSearchEngine = graph.torrentSearch) : TorrentSearchActions {
    override suspend fun add(row: TorrentResult): String = add(row, null)

    override suspend fun add(row: TorrentResult, catalogMetadata: Metadata?): String {
        graph.ready.await()
        val payload = if (row.providerId == JackettSearchProvider.ID) {
            withTimeout(30_000) {
                require(graph.settings.state.value.jackettEnabled) { "Jackett is disabled." }
                graph.jackett.download(row.jackettResult())
            }
        } else resolveBuiltin(row)
        return graph.library.add(payload, row.title, row.infoHash.orEmpty(),
            source = if (row.providerId == JackettSearchProvider.ID) "Jackett" else "TorrentSearch",
            catalogMetadata = catalogMetadata)
    }
    private suspend fun resolveBuiltin(row: TorrentResult): TorrentPayload = try {
        withTimeoutOrNull(28_000) {
            when (val link = engine.resolve(row)) {
                is TorrentLink.Magnet -> TorrentPayload.Magnet(link.value)
                is TorrentLink.FileUrl -> graph.torrentSearchNetwork.download(link.value)
            }
        } ?: error("Torrent link deadline exceeded")
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        if (e is CancellationException && e !is TimeoutCancellationException) throw e
        throw ApplicationActionFailure(R.string.torrent_search_link_unavailable)
    }
    override suspend fun files(hash: String) = graph.library.files(hash)
    override suspend fun preferred(hash: String, files: List<TorrentFile>) = preferredVideo(graph.store.item(hash), files)
}
