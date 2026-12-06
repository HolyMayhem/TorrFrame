package tv.torrserve.torrentsearch.engine

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchFailure
import tv.torrserve.torrentsearch.provider.SearchProvider
import java.io.IOException
import java.net.SocketTimeoutException

/** A single consumer owns aggregation, so parallel sources never mutate shared result state. */
class TorrentSearchEngine(val providers: List<SearchProvider>, private val sourceTimeout: Long = 18_000,
    private val concurrency: Int = 4, private val maxResults: Int = 1500,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default) {
    private data class Event(val source: SourceState, val batch: List<TorrentResult> = emptyList())
    fun search(target: SearchTarget, options: TorrentSearchOptions? = null): Flow<SearchSnapshot> = flow {
        val config=options?.normalized() ?: TorrentSearchOptions(sourceTimeoutMs=sourceTimeout)
        val resultOrder = if (config.preferRussian) compareByDescending<TorrentResult> { it.russianRelease }.then(order) else order
        val active = providers.filter { target.type in it.types && (config.enabledProviders==null || it.id in config.enabledProviders) }
        val sources = active.associate { it.id to SourceState(it.id, it.name) }.toMutableMap()
        val results = linkedMapOf<String, TorrentResult>()
        val queries = target.queries(config.titleMode)
        val titleMatcher = SearchTitles.Matcher(target)
        emit(SearchSnapshot(sources = sources.values.toList()))
        val slots = Semaphore(concurrency)
        channelFlow {
            active.forEach { provider -> launch {
                slots.withPermit {
                    val received = linkedMapOf<String, TorrentResult>()
                    var issue: SourcePhase? = null
                    send(Event(SourceState(provider.id, provider.name, SourcePhase.Searching)))
                    val attemptMs = if (queries.size > 1) (config.sourceTimeoutMs / 2).coerceAtLeast(1)
                        else config.sourceTimeoutMs
                    val finished = withTimeoutOrNull(config.sourceTimeoutMs) {
                        for (query in queries) {
                            val parsed = try {
                                withTimeoutOrNull(attemptMs) { provider.search(query, target.type) }
                                    ?: throw SearchFailure(SourcePhase.TimedOut)
                            } catch (e: Exception) {
                                currentCoroutineContext().ensureActive()
                                val failure = when (e) {
                                    is SearchFailure -> e.phase
                                    is TimeoutCancellationException, is SocketTimeoutException -> SourcePhase.TimedOut
                                    is CancellationException -> throw e
                                    is IOException -> SourcePhase.Unavailable
                                    else -> SourcePhase.InvalidResponse
                                }
                                if (failure == SourcePhase.AuthenticationRequired || failure == SourcePhase.AccessRestricted) {
                                    issue = failure
                                    break
                                }
                                if (issue == null) issue = failure
                                continue
                            }
                            val valid = parsed.filter(::hasValidRelease)
                            if (valid.size < parsed.size && issue == null) issue = SourcePhase.InvalidResponse
                            val batch = valid.filter(titleMatcher::accepts)
                            batch.forEach { row -> received[row.key] = received[row.key]?.let { merge(it, row) } ?: row }
                            if (batch.isNotEmpty())
                                send(Event(SourceState(provider.id, provider.name, SourcePhase.Searching, received.size), batch))
                            if (received.values.count(config::accepts) >= ENOUGH_RESULTS) break
                        }
                        true
                    }
                    if (finished == null) issue = SourcePhase.TimedOut
                    val phase = when {
                        received.isNotEmpty() -> if (issue == null) SourcePhase.Complete else SourcePhase.Partial
                        else -> issue ?: SourcePhase.Empty
                    }
                    send(Event(SourceState(provider.id, provider.name, phase, received.size, issue)))
                }
            } }
        }.collect { event ->
            sources[event.source.id] = event.source
            event.batch.forEach { row -> results[row.key] = results[row.key]?.let { merge(it, row) } ?: row }
            val visible = results.values.filter(config::accepts)
            emit(SearchSnapshot(visible.sortedWith(resultOrder).take(maxResults), sources.values.toList(),
                hiddenByFilters = results.size - visible.size))
        }
    }.flowOn(dispatcher)
    private fun hasValidRelease(row: TorrentResult): Boolean = row.title.isNotBlank() &&
        (row.infoHash != null || TorrentIdentity.web(row.detailsUrl) != null || TorrentIdentity.web(row.torrentUrl) != null)
    suspend fun resolve(row: TorrentResult): TorrentLink = withContext(dispatcher) {
        withTimeout(18_000) {
            requireNotNull(providers.firstOrNull { it.id == row.providerId }).resolve(row)
        }
    }
    private fun merge(a: TorrentResult, b: TorrentResult): TorrentResult {
        val preferred = when {
            a.magnet==null && b.magnet!=null -> b
            a.magnet!=null && b.magnet==null -> a
            a.quality.isBlank() && b.quality.isNotBlank() -> b
            else -> a
        }
        fun best(x: Long?, y: Long?) = listOfNotNull(x, y).maxOrNull()
        return preferred.copy(seeds = best(a.seeds, b.seeds), peers = best(a.peers, b.peers),
            sizeBytes = preferred.sizeBytes ?: a.sizeBytes ?: b.sizeBytes ?: TorrentSize.bytes(a.sizeText) ?: TorrentSize.bytes(b.sizeText),
            sizeText = preferred.sizeText ?: a.sizeText ?: b.sizeText, trackers = a.trackers + b.trackers,
            russianRelease = maxOf(a.russianRelease, b.russianRelease),
            mediaType = preferred.mediaType ?: a.mediaType ?: b.mediaType,
            releaseYear = preferred.releaseYear ?: a.releaseYear ?: b.releaseYear)
    }
    companion object {
        private const val ENOUGH_RESULTS = 8
        val order = compareByDescending<TorrentResult> { it.seeds?.takeIf { count -> count >= 0L } ?: -1L }
            .thenBy { it.title.lowercase(java.util.Locale.ROOT) }.thenBy { it.key }
    }
}
