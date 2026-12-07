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
    override suspend fun searchBatch(query: String, target: SearchTarget): ProviderBatch =
        searchCategory(query, if (target.type == MediaType.Movie) "Movies" else "TV Shows")

    internal suspend fun searchCategory(query: String, category: String): ProviderBatch {
        val config = settings()
        require(config.jackettEnabled && config.jackettConfigured) { "Configure and enable Jackett first." }
        val page = try { client.search(config, query, category) }
        catch (e: ServiceFailure) { throw SearchFailure.http(e.status, e) }
        return ProviderBatch(page.results.map(SearchResult::asTorrentResult), SourcePhase.InvalidResponse.takeIf { page.partial })
    }
    companion object { const val ID = "jackett" }
}

internal fun SearchResult.asTorrentResult() = TorrentResult(
    JackettSearchProvider.ID, "Jackett", title, seeds = seeds.toLong().takeIf { knownSeeds },
    peers = peers.toLong().takeIf { knownPeers }, sizeBytes = size.takeIf { it > 0 },
    magnet = link.takeIf { TorrentIdentity.hash(it) != null },
    torrentUrl = link.takeIf { TorrentIdentity.web(it) != null }, trackers = setOf(tracker.ifBlank { "Jackett" }),
    russianRelease = russianRelease, providerMetadata = metadata, reportedRussianAudio = "ru" in metadata.audioLanguages,
    reportedHash = hash, publishedAt = date.takeIf { it > 0 },
    mediaType = when (kind) { "Movies" -> MediaType.Movie; "TV Shows" -> MediaType.Series; else -> null },
)
