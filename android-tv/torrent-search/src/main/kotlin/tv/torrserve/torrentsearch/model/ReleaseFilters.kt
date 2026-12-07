package tv.torrserve.torrentsearch.model

import java.util.Locale

enum class ReleaseFacet {
    Resolution, Audio, Studio, Season, Source, Format, Color, VideoCodec, Subtitles;
    val advanced get() = this in setOf(Format, Color, VideoCodec, Subtitles)

    fun values(row: TorrentResult): Collection<String> = with(row.release) {
        when (this@ReleaseFacet) {
            Resolution -> listOfNotNull(resolution)
            Audio -> audioLanguages
            Studio -> studios
            Season -> scope.seasonNumbers.sorted().map(Int::toString)
            Source -> row.sourceIds
            Format -> formats
            Color -> color
            VideoCodec -> videoCodecs
            Subtitles -> when (hasSubtitles) { true -> listOf("available"); false -> listOf("none"); null -> emptyList() }
        }
    }
}

enum class ReleaseSort { Recommended, Seeds, SizeSmall, SizeLarge, Recent, Title }

data class ReleaseFilters(
    val values: Map<ReleaseFacet, Set<String>> = emptyMap(),
    val minBytes: Long? = null,
    val maxBytes: Long? = null,
    val minSeeds: Long? = null,
) {
    val activeCount get() = values.values.count(Set<String>::isNotEmpty) + listOfNotNull(minBytes, maxBytes, minSeeds).size

    fun toggle(facet: ReleaseFacet, value: String): ReleaseFilters {
        val selected = values[facet].orEmpty()
        val updated = if (value in selected) selected - value else selected + value
        return copy(values = if (updated.isEmpty()) values - facet else values + (facet to updated))
    }

    private fun accepts(row: TorrentResult, series: Boolean): Boolean {
        if (minSeeds != null && (row.seeds == null || row.seeds < minSeeds)) return false
        if (minBytes != null || maxBytes != null) {
            val size = row.releaseSize ?: return false
            if (minBytes != null && size < minBytes || maxBytes != null && size > maxBytes) return false
        }
        return values.all { (facet, selected) ->
            selected.isEmpty() || facet == ReleaseFacet.Season && !series || facet.values(row).any(selected::contains)
        }
    }

    fun apply(snapshot: SearchSnapshot, series: Boolean, sort: ReleaseSort): SearchSnapshot {
        val allowed = snapshot.results.filter { accepts(it, series) }
        val ordered = when (sort) {
            ReleaseSort.Recommended -> allowed
            ReleaseSort.Seeds -> allowed.sortedWith(descending { it.seeds })
            ReleaseSort.SizeSmall -> allowed.sortedWith(ascending { it.releaseSize })
            ReleaseSort.SizeLarge -> allowed.sortedWith(descending { it.releaseSize })
            ReleaseSort.Recent -> allowed.sortedWith(descending { it.publishedAt })
            ReleaseSort.Title -> allowed.sortedBy { it.title.lowercase(Locale.ROOT) }
        }
        return snapshot.copy(results = ordered, hiddenByFilters = snapshot.hiddenByFilters + snapshot.results.size - ordered.size)
    }

    companion object {
        fun facets(rows: List<TorrentResult>, series: Boolean): Map<ReleaseFacet, List<String>> =
            ReleaseFacet.entries.filter { series || it != ReleaseFacet.Season }.mapNotNull { facet ->
                val values = rows.flatMap { facet.values(it) }.distinct()
                val ordered = when (facet) {
                    ReleaseFacet.Season -> values.sortedBy(String::toInt)
                    ReleaseFacet.Resolution -> values.sortedBy { it.removeSuffix("p").toIntOrNull() }
                    else -> values.sortedBy { it.lowercase(Locale.ROOT) }
                }
                (facet to ordered).takeIf { ordered.isNotEmpty() }
            }.toMap()
    }
}
private val TorrentResult.releaseSize get() = sizeBytes ?: TorrentSize.bytes(sizeText)
private fun ascending(value: (TorrentResult) -> Long?) =
    compareBy<TorrentResult, Long?>(nullsLast(naturalOrder()), value)
private fun descending(value: (TorrentResult) -> Long?) =
    compareBy<TorrentResult, Long?>(nullsLast(reverseOrder()), value)
