package tv.torrframe.features.search

import tv.torrframe.core.storage.Settings
import tv.torrframe.core.network.ServiceFailure
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.ProviderBatch
import tv.torrserve.torrentsearch.provider.SearchFailure
import tv.torrserve.torrentsearch.provider.SearchProvider

/** Jackett uses the same aggregation, filters and TV result actions as built-in providers. */
class JackettSearchProvider(private val client: JackettClient, private val settings: () -> Settings) : SearchProvider {
    override val id = ID
    override val name = "Jackett"
    override suspend fun search(query: String, type: MediaType) = searchBatch(query, SearchTarget(query, type = type)).rows
    override suspend fun searchBatch(query: String, target: SearchTarget): ProviderBatch {
        val config = settings()
        require(config.jackettEnabled && config.jackettConfigured) { "Configure and enable Jackett first." }
        val page = try { client.search(config, query, if (target.type == MediaType.Movie) "Movies" else "TV Shows") }
        catch (e: ServiceFailure) { throw SearchFailure.http(e.status, e) }
        return ProviderBatch(page.results.map { row ->
            TorrentResult(ID, name, row.title, seeds = row.seeds.toLong().takeIf { row.knownSeeds },
                peers = row.peers.toLong().takeIf { row.knownPeers }, sizeBytes = row.size.takeIf { it > 0 },
                magnet = row.link.takeIf { TorrentIdentity.hash(it) != null },
                torrentUrl = row.link.takeIf { TorrentIdentity.web(it) != null },
                trackers = setOf(row.tracker.ifBlank { name }), russianRelease = row.russianRelease,
                reportedHash = row.hash, publishedAt = row.date.takeIf { it > 0 })
        }, SourcePhase.InvalidResponse.takeIf { page.partial })
    }
    companion object { const val ID = "jackett" }
}

internal fun TorrentResult.jackettResult() = SearchResult(key, title, magnet ?: requireNotNull(torrentUrl),
    infoHash.orEmpty(), sizeBytes ?: 0, (seeds ?: 0).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
    (peers ?: 0).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), trackers.joinToString(" · "), 0, emptySet(), russianRelease)
