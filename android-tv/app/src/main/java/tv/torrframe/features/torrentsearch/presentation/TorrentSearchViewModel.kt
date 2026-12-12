package tv.torrframe.features.torrentsearch.presentation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import tv.torrframe.core.models.Metadata
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.library.TorrentFilesFailure
import tv.torrframe.features.torrentsearch.data.TorrentSearchActions
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*

data class TorrentPlayback(val hash: String, val file: TorrentFile)
enum class TorrentSearchSource { Builtin, Jackett, All }
enum class TorrentActionError { Add, Files, Link }
data class TorrentSearchUi(val target: SearchTarget? = null, val snapshot: SearchSnapshot = SearchSnapshot(),
    val queries: List<String> = emptyList(), val options: TorrentSearchOptions = TorrentSearchOptions(),
    val filters: ReleaseFilters = ReleaseFilters(), val sort: ReleaseSort = ReleaseSort.Recommended,
    val russianOverride: Boolean? = null,
    val starting: Boolean = false, val adding: String? = null, val added: Set<String> = emptySet(),
    val actionError: TorrentActionError? = null, val searchError: Boolean = false,
    val loadingFiles: Boolean = false, val fileProblem: TorrentFilesFailure? = null,
    val files: List<TorrentFile> = emptyList(), val fileHash: String? = null, val play: TorrentPlayback? = null, val source: TorrentSearchSource = TorrentSearchSource.Builtin) {
    val searching get() = !searchError && (starting || snapshot.searching)
    val preferRussian get() = russianOverride ?: options.preferRussian
}
class TorrentSearchViewModel(private val engine: TorrentSearchEngine, private val actions: TorrentSearchActions,
    private val saved: SavedStateHandle,
    private val options: suspend () -> TorrentSearchOptions = { TorrentSearchOptions() },
    private val prepare: suspend (SearchTarget,TorrentSearchOptions) -> SearchTarget = { target, _ -> target },
    private val jackettEngine: TorrentSearchEngine? = null,
    private val unifiedEngine: TorrentSearchEngine = engine,
    private val onSearchCompleted: (String, SearchSnapshot) -> Unit = { _, _ -> },
    private val observedReleases: suspend () -> Map<String, ReleaseMetadata> = { emptyMap() }) : ViewModel() {
    private val mutable = MutableStateFlow(TorrentSearchUi())
    val state = mutable.asStateFlow()
    private var searchJob: Job? = null
    private var actionJob: Job? = null
    private var generation = 0
    private var catalogMetadata: Metadata? = null
    init {
        saved.get<String>("torrentTitle")?.let { title -> open(SearchTarget(title,saved["torrentOriginal"] ?: "",saved["torrentYear"],
            if (saved.get<String>("torrentType") == "Series") MediaType.Series else MediaType.Movie,saved["torrentTmdbId"],
            saved.get<ArrayList<String>>("torrentAliases").orEmpty().chunked(2).mapNotNull { entry ->
                entry.getOrNull(1)?.let {
                    SearchAlias(entry[0], it, entry[0] in saved.get<ArrayList<String>>("torrentTransliterations").orEmpty())
                }
            }, saved["torrentEndYear"], imdbId = saved["torrentImdbId"]),
            TorrentSearchSource.entries.firstOrNull { it.name == saved.get<String>("torrentSource") } ?: TorrentSearchSource.Builtin,
            saved.get<String>("torrentCatalogMetadata")?.let { runCatching { Metadata.from(JSONObject(it)) }.getOrNull() }) }
    }
    fun open(target: SearchTarget, source: TorrentSearchSource = TorrentSearchSource.Builtin, catalogMetadata: Metadata? = null) {
        start(target, source, catalogMetadata, TorrentSearchUi())
    }

    private fun start(target: SearchTarget, source: TorrentSearchSource, catalogMetadata: Metadata?, previous: TorrentSearchUi) {
        searchJob?.cancel(); actionJob?.cancel(); val version = ++generation
        this.catalogMetadata = catalogMetadata
        saved["torrentCatalogMetadata"] = catalogMetadata?.json()?.toString()
        saved["torrentSource"] = source.name; saved["torrentTitle"] = target.title; saved["torrentOriginal"] = target.originalTitle; saved["torrentYear"] = target.year; saved["torrentType"] = target.type.name; saved["torrentTmdbId"] = target.tmdbId
        saved["torrentAliases"] = ArrayList(target.aliases.flatMap { listOf(it.title, it.language) })
        saved["torrentEndYear"] = target.seriesEndYear
        saved["torrentImdbId"] = target.imdbId
        saved["torrentTransliterations"] = ArrayList(target.aliases.filter { it.transliteration }.map { it.title })
        val filters = if (source == previous.source) previous.filters
            else previous.filters.copy(values = previous.filters.values - ReleaseFacet.Source)
        mutable.value = TorrentSearchUi(target = target, queries = target.queries(), starting = true, source = source,
            options = previous.options, filters = filters, sort = previous.sort, russianOverride = previous.russianOverride,
            added = previous.added)
        searchJob = viewModelScope.launch {
            try {
                val searchEngine = when (source) {
                    TorrentSearchSource.Jackett -> requireNotNull(jackettEngine)
                    TorrentSearchSource.All -> unifiedEngine
                    TorrentSearchSource.Builtin -> engine
                }
                val config=options().let {
                    when (source) {
                        TorrentSearchSource.Jackett -> it.copy(enabledProviders = setOf("jackett"))
                        TorrentSearchSource.All -> it.copy(enabledProviders = it.enabledProviders?.plus(
                            unifiedEngine.providers.map { provider -> provider.id } - engine.providers.map { provider -> provider.id }.toSet()))
                        TorrentSearchSource.Builtin -> it
                    }
                }.let { config -> previous.russianOverride?.let { config.copy(preferRussian = it) } ?: config }.normalized()
                val queryTarget=if(searchEngine.providers.any { it.enabled && target.type in it.types && config.enabledProviders?.contains(it.id) != false })prepare(target,config)else target
                if(version!=generation)return@launch
                mutable.update { it.copy(options=config,queries=queryTarget.queries(config.titleMode, config.preferRussian, config.preferredTitleLanguages)) }
                searchEngine.search(queryTarget, config, observedReleases()).collect { snapshot ->
                    if (version == generation) {
                        mutable.update { it.copy(snapshot=snapshot,starting=false) }
                    }
                }
                if (version == generation) onSearchCompleted(source.name.lowercase(java.util.Locale.ROOT), state.value.snapshot)
            }
            catch (e: Exception) { if (e is CancellationException) throw e; if(version==generation) mutable.update { it.copy(starting=false,searchError=true) } }
        }
    }
    fun filter(filters: ReleaseFilters) { mutable.update { it.copy(filters = filters) } }
    fun sort(sort: ReleaseSort) { mutable.update { it.copy(sort = sort) } }
    fun toggleRussian() { mutable.update { it.copy(russianOverride = !it.preferRussian) } }
    fun jackettAvailable(): Boolean {
        val type = state.value.target?.type ?: return false
        return jackettEngine?.providers?.any { it.enabled && type in it.types } == true
    }

    fun source(source: TorrentSearchSource) {
        val previous = state.value
        if (previous.adding == null && previous.source != source &&
            (source != TorrentSearchSource.Jackett || jackettAvailable()))
            previous.target?.let { start(it, source, catalogMetadata, previous) }
    }
    fun retry() {
        val previous = state.value
        if (previous.adding == null) previous.target?.let { start(it, previous.source, catalogMetadata, previous) }
    }
    fun close() {
        generation++; searchJob?.cancel(); actionJob?.cancel(); saved["torrentTitle"] = null
        catalogMetadata = null; saved["torrentCatalogMetadata"] = null
        mutable.value = TorrentSearchUi()
    }
    fun act(row: TorrentResult, watch: Boolean) {
        if (state.value.adding != null) return
        val version = generation
        val selected = catalogMetadata
        mutable.update { it.copy(adding=row.key, actionError=null, fileProblem=null) }
        actionJob = viewModelScope.launch {
            var added = false
            try {
                val hash = actions.add(row, selected); added = true
                if (version != generation) return@launch
                mutable.update { it.copy(added=it.added+row.key) }
                if (watch) {
                    mutable.update { it.copy(loadingFiles = true) }
                    val files = actions.files(hash)
                    require(files.isNotEmpty())
                    val preferred = actions.preferred(hash,files)
                    if (version != generation) return@launch
                    mutable.update { if(preferred!=null) it.copy(play=TorrentPlayback(hash,preferred)) else it.copy(files=files,fileHash=hash) }
                }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if (version == generation) mutable.update {
                    val error = when {
                        added -> TorrentActionError.Files
                        e is tv.torrframe.core.server.ApplicationActionFailure && e.resource == tv.torrframe.R.string.torrent_search_link_unavailable -> TorrentActionError.Link
                        else -> TorrentActionError.Add
                    }
                    it.copy(actionError = error, fileProblem = e as? TorrentFilesFailure)
                }
            } finally { if(version==generation) mutable.update { it.copy(adding=null, loadingFiles=false) } }
        }
    }
    fun chooseFile(file: TorrentFile) { val hash=state.value.fileHash ?: return; mutable.update { it.copy(play=TorrentPlayback(hash,file),files=emptyList(),fileHash=null) } }
    fun closeFiles() { mutable.update { it.copy(files=emptyList(),fileHash=null) } }
    fun consumePlay() { mutable.update { it.copy(play=null) } }
}
