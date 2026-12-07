package tv.torrserve.torrentsearch

import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.model.*

class ReleaseFiltersTest {
    private val first = TorrentResult("built-in", "Built-in", "Series S01-S03 1080p WEB-DL LostFilm",
        seeds = 7, sizeText = "2 GiB", sourceIds = setOf("built-in", "jackett"))
    private val second = TorrentResult("jackett", "Jackett", "Series S02E03 2160p BluRay HDR10+ Subs RU",
        seeds = 15, sizeBytes = 8 * TorrentSearchOptions.GIB, publishedAt = 123)
    private val unknown = TorrentResult("jackett", "Jackett", "Series")
    private val snapshot = SearchSnapshot(listOf(unknown, first, second), hiddenByFilters = 3)

    @Test fun combinesDimensionsAndIncludesAllMergedSourcesAndCoveredSeasons() {
        val spec = ReleaseFilters().toggle(ReleaseFacet.Audio, "ru")
            .toggle(ReleaseFacet.Source, "jackett").toggle(ReleaseFacet.Season, "2").copy(minSeeds = 5)
        val filtered = spec.apply(snapshot, true, ReleaseSort.Recommended)
        assertEquals(listOf(first), filtered.results)
        assertEquals(5, filtered.hiddenByFilters)
        assertEquals(listOf("1", "2", "3"), ReleaseFilters.facets(snapshot.results, true)[ReleaseFacet.Season])
        assertFalse(ReleaseFacet.Season in ReleaseFilters.facets(snapshot.results, false))
    }

    @Test fun keepsUnknownLastAndExcludesItOnlyForActiveThresholds() {
        assertEquals(listOf(first, second, unknown), ReleaseFilters().apply(snapshot, true, ReleaseSort.SizeSmall).results)
        assertEquals(listOf(second, first, unknown), ReleaseFilters().apply(snapshot, true, ReleaseSort.SizeLarge).results)
        assertEquals(listOf(second, first, unknown), ReleaseFilters().apply(snapshot, true, ReleaseSort.Seeds).results)
        assertEquals(listOf(second, unknown, first), ReleaseFilters().apply(snapshot, true, ReleaseSort.Recent).results)
        assertEquals(listOf(first), ReleaseFilters(maxBytes = 4 * TorrentSearchOptions.GIB).apply(snapshot, true, ReleaseSort.Seeds).results)
    }
}
