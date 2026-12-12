package tv.torrframe.features.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import tv.torrframe.AppGraph
import tv.torrframe.core.models.*
import tv.torrframe.features.catalog.domain.*

data class LibraryFileRequest(val hash: String, val problem: TorrentFilesFailure? = null)

data class LibraryUi(val items: List<LibraryItem> = emptyList(), val busy: Boolean = false,
    val message: String = "", val files: List<TorrentFile> = emptyList(), val fileHash: String? = null, val syncFailed: Boolean = false, val syncFailure: Int? = null,
    val savedLists: Set<CatalogUserList> = emptySet(), val fileRequest: LibraryFileRequest? = null)
class LibraryViewModel(private val graph: AppGraph) : ViewModel() {
    val initialLocalLoad = CompletableDeferred<Unit>()
    private val mutable = MutableStateFlow(LibraryUi())
    val state = mutable.asStateFlow()
    val metadataEditor get() = graph.metadataEditor
    init {
        viewModelScope.launch {
            try {
                graph.ready.await()
                graph.catalogUserLists.load()
                graph.catalogUserLists.entries.collect { entries ->
                    mutable.update { ui -> ui.copy(savedLists = CatalogUserList.entries.filter { list ->
                        entries.any { it.contains(list) }
                    }.toSet()) }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                mutable.update { it.copy(message = friendly(e)) }
            }
        }
        viewModelScope.launch {
            try { graph.library.items.collect { items ->
                mutable.update { it.copy(items = items.groupedLibrary()) }; initialLocalLoad.complete(Unit)
            } } catch (e: Exception) {
                if (e is CancellationException) throw e
                mutable.update { it.copy(message = friendly(e)) }
                initialLocalLoad.complete(Unit)
            }
        }
        refresh()
    }
    fun clearMessage() { mutable.update { it.copy(message = "") } }
    private fun operation(onFailure: (Exception) -> Unit = {}, block: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try { graph.ready.await(); block() }
            catch (e: Exception) { if (e is CancellationException && e !is TimeoutCancellationException) throw e; onFailure(e); mutable.update { it.copy(message = friendly(e)) } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun refresh() = operation(onFailure = { error -> mutable.update { it.copy(syncFailed = true, syncFailure = (error as? tv.torrframe.core.network.ServiceFailure)?.status) } }) {
        graph.library.sync(); mutable.update { it.copy(syncFailed = false, syncFailure = null) }
    }
    fun addMagnet(value: String, done: (String) -> Unit) = operation { done(graph.library.addMagnet(value)) }
    fun files(hash: String, done: suspend (List<TorrentFile>) -> Unit = {}) {
        if (state.value.busy) return
        val request = LibraryFileRequest(hash)
        mutable.update { it.copy(fileRequest = request) }
        operation {
            val files = try {
                graph.library.groupFiles(hash)
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) {
                    mutable.update { if (it.fileRequest === request) it.copy(fileRequest = null) else it }
                    throw e
                }
                val problem = e as? TorrentFilesFailure ?: TorrentFilesFailure(TorrentFilesIssue.Unavailable)
                mutable.update { if (it.fileRequest === request) it.copy(fileRequest = request.copy(problem = problem)) else it }
                return@operation
            }
            if (state.value.fileRequest !== request) return@operation
            mutable.update { it.copy(files = files, fileHash = hash, fileRequest = null) }
            done(files)
        }
    }
    internal suspend fun resolveEpisodeSeries(metadata: Metadata, language: String, opened: Boolean): CatalogRef? =
        graph.catalog.episodeSeries(metadata, language, opened || graph.performance.current().preload)

    internal val currentEpisodeLanguage get() = graph.settings.state.value.language
    internal val currentPosterLanguage get() = graph.settings.state.value.catalogNetwork.posterLanguage
    internal val posterLanguage = graph.settings.state.map { it.catalogNetwork.posterLanguage }.distinctUntilChanged()
    internal val episodeLanguage = graph.settings.state.map { it.language }.distinctUntilChanged()
    internal suspend fun cachedSeasonPosters(ref: CatalogRef, numbers: List<Int>, language: String): Map<Int, String> {
        val headers = graph.catalog.cachedItem(ref, language)?.seasonPosters.orEmpty()
        return numbers.mapNotNull { number ->
            val poster = graph.catalog.cachedSeason(ref, number, language)?.poster?.takeIf(String::isNotBlank) ?: headers[number]
            poster?.takeIf(String::isNotBlank)?.let { number to it }
        }.toMap()
    }
    internal suspend fun seasonPosters(ref: CatalogRef, language: String): Map<Int, String> {
        if (!graph.performance.current().preload) return emptyMap()
        return graph.catalog.details(ref, language)
            .first { !it.data?.item?.seasonPosters.isNullOrEmpty() || !it.loading }
            .data?.item?.seasonPosters.orEmpty()
    }
    internal fun seasonDetails(ref: CatalogRef, number: Int, language: String) =
        graph.catalog.season(ref, number, language)
    internal suspend fun seasons(hash: String, files: List<TorrentFile>) = graph.library.seasons(hash, files)
    fun closeFiles() { mutable.update { it.copy(files = emptyList(), fileHash = null, fileRequest = null) } }
    fun remove(hash: String, done: () -> Unit) = operation { graph.library.removeGroup(hash); done() }
    fun clear(done: () -> Unit) = operation { graph.library.clear(); done() }
    fun metadata(hash: String) = operation {
        val found = graph.library.refreshMetadata(hash, force = true)
        mutable.update { it.copy(message = if(found) "Metadata updated." else "No confident match found, or the provider is unavailable. The original title is retained.") }
    }
}
fun friendly(e: Exception): String = when(e) {
    is tv.torrframe.core.network.ServiceFailure -> e.message.orEmpty()
    is IllegalArgumentException, is IllegalStateException -> e.message?.take(200) ?: "Unable to complete the action."
    is TimeoutCancellationException -> "Timed out waiting for torrent metadata. Try again later."
    else -> "Unable to complete the action. Check the server and network connection."
}


internal fun Metadata.episodeSeriesRef(): CatalogRef? = takeIf {
    kind == MediaKind.Tv && provider.uppercase(java.util.Locale.ROOT) in setOf("TMDB", "CUB")
}?.id?.toIntOrNull()?.takeIf { it > 0 }?.let { CatalogRef(it, CatalogType.Tv) }

internal suspend fun CatalogRepository.episodeSeries(metadata: Metadata, language: String, allowSearch: Boolean): CatalogRef? {
    metadata.episodeSeriesRef()?.let { return it }
    if (!allowSearch || metadata.kind != MediaKind.Tv || metadata.year == null) return null
    val title = metadata.originalTitle.ifBlank { metadata.title }
    val candidates = search(title, language).first { it.data != null || !it.loading }.data
    return matchEpisodeSeries(metadata, candidates?.items.orEmpty())
}

internal fun matchEpisodeSeries(metadata: Metadata, items: List<CatalogItem>): CatalogRef? {
    val year = metadata.year ?: return null
    if (metadata.kind != MediaKind.Tv) return null
    fun key(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
        .lowercase(java.util.Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    val names = listOf(metadata.title, metadata.originalTitle).map(::key).filter(String::isNotBlank).toSet()
    return items.asSequence().filter { item ->
        item.ref.type == CatalogType.Tv && item.year == year &&
            (key(item.title) in names || key(item.originalTitle) in names)
    }.map { it.ref }.distinct().toList().singleOrNull()
}
