package tv.torrframe.features.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.torrframe.core.models.TorrentFile

internal data class SeasonFile(val file: TorrentFile, val label: EpisodeParser.Label)

internal data class SeasonGroup(val number: Int?, val entries: List<SeasonFile>) {
    private val episodeProgress = buildMap<Int, Float> {
        this@SeasonGroup.entries.forEach { entry ->
            val fraction = entry.file.watchedFraction
            entry.label.episodes.forEach { put(it, maxOf(fraction, get(it) ?: 0f)) }
        }
    }
    val episodeCount = episodeProgress.size
    val watchedCount = episodeProgress.values.count { it == 1f }
    val hasHistory = entries.any { it.file.position > 0 }
    val progress = if (episodeCount == 0) 0f else episodeProgress.values.sum() / episodeCount
}

internal class SeasonGrouping(val groups: List<SeasonGroup>) {
    private val entries = groups.flatMap { it.entries }
    private val multipleShows = entries.asSequence().filter { it.label.season != null && it.label.show.isNotBlank() }
        .groupBy { it.file.hash }.filterValues { files -> files.map { it.label.show }.distinct().size > 1 }.keys
    fun isUnambiguousShow(hash: String) = hash !in multipleShows
    val hasEpisodes = groups.any { it.number != null && it.episodeCount > 0 }

    private val numberedGroups = groups.filter { it.number != null }
    // Multiple versions of the same episode (or the same multi-episode file) are one set.
    private val distinctEpisodeFiles = groups.sumOf { group ->
        group.entries.map { it.label.episodes }.filter(List<Int>::isNotEmpty).distinct().size
    }
    fun canGroupBySeasons(knownSeries: Boolean): Boolean =
        entries.size >= 2 && (distinctEpisodeFiles >= 2 || (knownSeries && numberedGroups.size >= 2))
    val lastPlayed = latest(entries.filter { it.file.position > 0 })?.file

    fun continueWatching(allowOtherTorrents: Boolean): TorrentFile? {
        val last = lastPlayed ?: return null
        return if (last.watchedFraction < 1f) last else nextAfter(last, allowOtherTorrents)
    }

    fun nextAfter(file: TorrentFile, allowOtherTorrents: Boolean): TorrentFile? {
        val current = entries.firstOrNull { it.file.hash == file.hash && it.file.id == file.id } ?: return null
        val season = current.label.season?.takeIf { it > 0 } ?: return null
        val episodes = current.label.episodes
        val last = episodes.lastOrNull() ?: return null
        if (!consecutive(episodes)) return null
        val eligible = entries.filter { entry ->
            (entry.file.hash == file.hash || allowOtherTorrents) && sameShow(current, entry)
        }
        val sameSeason = eligible.filter { it.label.season == season && it.label.episodes.any { n -> n > last } }
        if (sameSeason.isNotEmpty()) return version(sameSeason.filter { startsAt(it, last + 1) })
        if (eligible.any { it.label.season == season && it.label.episodes.isEmpty() }) return null
        return version(eligible.filter { it.label.season == season + 1 && startsAt(it, 1) })
    }

    private fun sameShow(current: SeasonFile, candidate: SeasonFile): Boolean {
        val a = current.label.show
        val b = candidate.label.show
        if (a.isNotBlank() && b.isNotBlank()) return a == b
        if (candidate.file.hash != current.file.hash) return false
        // A nameless file is ambiguous if this torrent contains multiple distinct shows.
        return current.file.hash !in multipleShows
    }

    private fun startsAt(entry: SeasonFile, first: Int) =
        entry.label.episodes.firstOrNull() == first && consecutive(entry.label.episodes)

    private fun consecutive(episodes: List<Int>) = episodes.zipWithNext().all { (a, b) -> b == a + 1 }

    private fun version(candidates: List<SeasonFile>): TorrentFile? =
        (candidates.singleOrNull() ?: latest(candidates.filter { it.file.position > 0 }))?.file

    private fun latest(candidates: List<SeasonFile>): SeasonFile? {
        val recent = candidates.maxOfOrNull { it.file.updatedAt }?.takeIf { it > 0 } ?: return null
        return candidates.singleOrNull { it.file.updatedAt == recent }
    }
}

/** Cache the immutable file layout. History changes only rebuild the lightweight projection. */
internal class SeasonGroupingCache {
    private data class Path(val hash: String, val id: Int, val path: String)
    private data class Entry(val paths: List<Path>, val order: List<Int>, val labels: List<EpisodeParser.Label>)
    private val cache = LinkedHashMap<String, Entry>(8, .75f, true)

    suspend fun group(hash: String, files: List<TorrentFile>): SeasonGrouping = withContext(Dispatchers.Default) {
        val videos = files.filter { it.isVideo }
        val paths = videos.map { Path(it.hash, it.id, it.path) }
        val layout = synchronized(cache) { cache[hash]?.takeIf { it.paths == paths } } ?: layout(paths).also { computed ->
            synchronized(cache) {
                cache[hash] = computed
                if (cache.size > 8) cache.remove(cache.keys.first())
            }
        }
        SeasonGrouping(layout.order.map { SeasonFile(videos[it], layout.labels[it]) }
            .groupBy { it.label.season }.map { (number, entries) -> SeasonGroup(number, entries) })
    }

    private fun layout(paths: List<Path>): Entry {
        val parsed = paths.map { EpisodeParser.parse(it.path) }
        val seasonsByHash = paths.indices.groupBy { paths[it].hash }.mapValues { (_, indices) ->
            indices.filter { parsed[it].season != null && parsed[it].season != 0 }
        }
        val labels = paths.indices.map { index ->
            val label = parsed[index]
            if (label.season != null || label.episodes.isEmpty()) label else {
                val recognized = seasonsByHash[paths[index].hash].orEmpty().map { parsed[it] }
                val matching = if (label.show.isNotBlank()) recognized.filter { it.show == label.show } else recognized
                val season = matching.mapNotNull { it.season }.distinct().singleOrNull()
                val hasNearbyEpisode = label.show.isNotBlank() && matching.any { known ->
                    known.episodes.any { n -> label.episodes.any { kotlin.math.abs(it - n) == 1 } }
                }
                if (label.unlabelled && (season == null || !hasNearbyEpisode)) label.copy(episodes = emptyList())
                else label.copy(season = season)
            }
        }
        val order = paths.indices.sortedWith(compareBy<Int> { labels[it].season ?: Int.MAX_VALUE }
            .thenBy { labels[it].episodes.firstOrNull() ?: Int.MAX_VALUE }
            .thenBy { labels[it].episodes.lastOrNull() ?: Int.MAX_VALUE }
            .thenBy { paths[it].path }.thenBy { paths[it].hash }.thenBy { paths[it].id })
        return Entry(paths, order, labels)
    }
}
