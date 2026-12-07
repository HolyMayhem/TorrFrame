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
    fun search(target: SearchTarget, options: TorrentSearchOptions? = null,
        observedReleases: Map<String, ReleaseMetadata> = emptyMap()): Flow<SearchSnapshot> = flow {
        val config=options?.normalized() ?: TorrentSearchOptions(sourceTimeoutMs=sourceTimeout)
        val resultOrder = if (config.preferRussian) compareByDescending(TorrentResult::russianPriority).then(order) else order
        val active = providers.filter { it.enabled && target.type in it.types && (config.enabledProviders==null || it.id in config.enabledProviders) }
        val sources = active.associate { it.id to SourceState(it.id, it.name) }.toMutableMap()
        val results = linkedMapOf<String, TorrentResult>()
        val plan = target.queryPlan(config.titleMode, config.preferRussian, config.preferredTitleLanguages)
        val titleMatcher = SearchTitles.Matcher(target)
        emit(SearchSnapshot(sources = sources.values.toList()))
        val slots = Semaphore(concurrency)
        channelFlow {
            active.forEach { provider -> launch {
                slots.withPermit {
                    val received = linkedMapOf<String, TorrentResult>()
                    var issue: SourcePhase? = null
                    send(Event(SourceState(provider.id, provider.name, SourcePhase.Searching)))
                    val budget = provider.timeoutMs ?: config.sourceTimeoutMs
                    val attemptMs = if (provider.timeoutMs == null && plan.all.size > 1) budget / 2 else budget
                    val finished = withTimeoutOrNull(budget) {
                        for (query in plan.all) {
                            val visible = received.values.filter(config::accepts)
                            val needsLocalized = (config.preferRussian || "ru" in config.preferredTitleLanguages) && query == plan.localized &&
                                visible.count { it.russianPriority > 0 } < MIN_LANGUAGE_MATCHES
                            if (visible.size >= ENOUGH_RESULTS && !needsLocalized) break
                            if (query !in plan.primary && visible.size >= MIN_FALLBACK_RESULTS) continue
                            val parsed = try {
                                withTimeoutOrNull(attemptMs) { provider.searchBatch(query, target) }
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
                                if (failure in setOf(SourcePhase.AuthenticationRequired, SourcePhase.AccessRestricted, SourcePhase.Unsupported)) {
                                    issue = failure
                                    break
                                }
                                if (issue == null) issue = failure
                                continue
                            }
                            if (issue == null) issue = parsed.issue
                            val valid = parsed.rows.filter(::hasValidRelease)
                            if (valid.size < parsed.rows.size && issue == null) issue = SourcePhase.InvalidResponse
                            val batch = valid.filter(titleMatcher::accepts).map { row ->
                                val observed = observedReleases[row.infoHash]
                                if (observed == null) row else row.copy(fileMetadata = observed)
                            }
                            batch.forEach { row -> received[row.key] = received[row.key]?.let { merge(it, row) } ?: row }
                            if (batch.isNotEmpty())
                                send(Event(SourceState(provider.id, provider.name, SourcePhase.Searching, received.size), batch))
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
    suspend fun resolve(row: TorrentResult): TorrentLink = resolveUsing(row) { it }

    suspend fun <T : Any> resolveUsing(row: TorrentResult, timeoutMs: Long = 18_000, consume: suspend (TorrentLink) -> T): T =
        withContext(dispatcher) {
            withTimeout(timeoutMs) {
                val candidates = listOf(row) + row.alternateLinks
                val attemptMs = if (candidates.size > 1) timeoutMs / 2 else timeoutMs
                for (candidate in candidates) {
                    val provider = providers.firstOrNull { it.id == candidate.providerId } ?: continue
                    try {
                        withTimeoutOrNull(attemptMs) { consume(provider.resolve(candidate)) }?.let { return@withTimeout it }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { currentCoroutineContext().ensureActive() }
                }
                error("No downloadable torrent link")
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
            releaseYear = preferred.releaseYear ?: a.releaseYear ?: b.releaseYear,
            reportedRussianAudio = a.reportedRussianAudio || b.reportedRussianAudio,
            titleMetadata = preferred.titleMetadata.merge(if (preferred === a) b.titleMetadata else a.titleMetadata),
            providerMetadata = a.providerMetadata.merge(b.providerMetadata),
            fileMetadata = a.fileMetadata ?: b.fileMetadata,
            imdbId = preferred.imdbId ?: a.imdbId ?: b.imdbId,
            publishedAt = preferred.publishedAt ?: a.publishedAt ?: b.publishedAt,
            sourceIds = a.sourceIds + b.sourceIds, sourceNames = a.sourceNames + b.sourceNames,
            alternateLinks = (listOf(a, b) + a.alternateLinks + b.alternateLinks)
                .distinctBy { listOf(it.providerId, it.magnet, it.torrentUrl, it.detailsUrl) }
                .filterNot { it.providerId == preferred.providerId && it.magnet == preferred.magnet &&
                    it.torrentUrl == preferred.torrentUrl && it.detailsUrl == preferred.detailsUrl }
                .take(8).map { it.copy(alternateLinks = emptyList()) })
    }
    companion object {
        private const val ENOUGH_RESULTS = 8
        private const val MIN_LANGUAGE_MATCHES = 2
        private const val MIN_FALLBACK_RESULTS = 2
        val order = compareByDescending<TorrentResult> { it.seeds?.takeIf { count -> count >= 0L } ?: -1L }
            .thenBy { it.title.lowercase(java.util.Locale.ROOT) }.thenBy { it.key }
    }
}
