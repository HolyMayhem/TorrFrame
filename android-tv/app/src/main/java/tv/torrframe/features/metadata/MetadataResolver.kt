package tv.torrframe.features.metadata

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.torrframe.core.database.MetadataCache
import tv.torrframe.core.models.*
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.MetadataPriority

class MetadataResolver(private val providers: MetadataSource, private val store: MetadataCache,
    private val bypassCache:(String)->Boolean = { false }) {
    private val permits = Semaphore(2)
    private class WorkLock(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val locks = mutableMapOf<String, WorkLock>()
    private suspend fun <T> withKeyLock(key: String, block: suspend () -> T): T {
        val lock = synchronized(locks) { locks.getOrPut(key) { WorkLock() }.also { it.users++ } }
        try { return lock.mutex.withLock { block() } }
        finally { synchronized(locks) { if (--lock.users == 0) locks.remove(key) } }
    }
    private sealed interface Lookup {
        data class Found(val match: MetadataMatch) : Lookup
        data object Missing : Lookup
        data object Ambiguous : Lookup
    }

    suspend fun resolve(sources: List<String>, s: Settings, forceRefresh: Boolean = false): Metadata? = withContext(Dispatchers.IO) {
        val order = (if (s.aniListEnabled) listOf("AniList") else emptyList()) + MetadataPriority.normalized(s.metadataOrder)
        for (provider in order) {
            when (val result = resolveProvider(sources, s, provider, forceRefresh)) {
                is Lookup.Found -> return@withContext result.match.value
                Lookup.Ambiguous -> return@withContext null
                Lookup.Missing -> Unit
            }
        }
        null
    }

    internal suspend fun refreshIdentity(value: Metadata, settings: Settings): Metadata? = withContext(Dispatchers.IO) {
        providers.details(MetadataMatch(value), settings).takeIf { it.sameIdentity(value) }
    }

    private fun Metadata.sameIdentity(other: Metadata) =
        provider == other.provider && id.isNotBlank() && id == other.id && kind == other.kind

    private suspend fun resolveProvider(sources: List<String>, s: Settings, provider: String, forceRefresh: Boolean): Lookup {
        val names = MediaNameParser.candidates(sources, provider, s.language)
        val episodic = names.any { it.parsed.season != null }
        val candidates = names.map { it.parsed }.filter { !episodic || it.kind == MediaKind.Tv }
            .map { if (episodic) it.copy(year = null) else it }
            .distinctBy { Triple(MediaNameParser.normalized(it.title), it.year, it.kind) }
            .take(if (provider == "AniList") 2 else 4)
        if (candidates.isEmpty()) return Lookup.Missing
        val key = "v5|$provider|${s.language}|" + candidates.joinToString("|") {
            "${MediaNameParser.normalized(it.title)}:${it.year}:${it.kind}"
        }
        return withKeyLock(key) {
            val bypass = bypassCache(provider)
            if (!bypass) {
                if (forceRefresh) store.removeCache(key)
                val cached = store.cached(key)
                if (cached.present) return@withKeyLock cached.value?.let { Lookup.Found(MetadataMatch(it)) } ?: Lookup.Missing
            }
            permits.withPermit {
                try {
                    val matches = mutableListOf<MetadataMatch>()
                    val searchesByKind = provider == "TMDB" || provider == "OMDb"
                    suspend fun find(candidate: ParsedName) {
                        val title = MediaNameParser.normalized(candidate.title)
                        if (title.isBlank() || (title.length < 3 && candidate.year == null && !episodic)) return
                        matches += providers.search(candidate, s, provider).filter { match ->
                            val value = match.value
                            value.id.isNotBlank() && ((!episodic && !searchesByKind) || value.kind == candidate.kind) &&
                                (candidate.year == null || candidate.year == value.year) &&
                                (listOf(value.title, value.originalTitle) + match.aliases)
                                    .any { MediaNameParser.normalized(it) == title }
                        }
                    }
                    candidates.forEach { find(it) }
                    if (!episodic && searchesByKind) {
                        // Without an episode marker the same title and year can refer to either type.
                        candidates.take(2).forEach { find(it.copy(kind = MediaKind.Tv)) }
                    }
                    val distinct = matches.distinctBy { it.value.kind to it.value.id }
                    if (distinct.size > 1) return@withPermit Lookup.Ambiguous
                    val value = distinct.singleOrNull()?.let { match ->
                        providers.details(match, s).takeIf { it.sameIdentity(match.value) }
                    }
                    if (!bypass) store.cache(key, value)
                    value?.let { Lookup.Found(MetadataMatch(it)) } ?: Lookup.Missing
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Lookup.Missing
                }
            }
        }
    }
}
