package tv.torrframe.library

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.features.catalog.domain.CatalogParser
import tv.torrframe.features.catalog.domain.CatalogType
import tv.torrframe.features.catalog.domain.CatalogItem
import tv.torrframe.features.catalog.domain.CatalogRef
import tv.torrframe.core.models.MediaKind
import tv.torrframe.core.models.Metadata
import tv.torrframe.features.library.matchEpisodeSeries

class SeasonMetadataTests {
    @Test fun parsesSeasonAndEpisodeMetadataWithSizedArtworkAndExactNumbers() {
        val data = JSONObject("""{
            "season_number":2,"poster_path":"/second.jpg","episodes":[
                {"season_number":2,"episode_number":5,"name":"Fifth","overview":"Summary","still_path":"/frame.jpg","runtime":44,"air_date":"2025-02-08"},
                {"season_number":3,"episode_number":6,"name":"Wrong season"},
                {"season_number":2,"episode_number":7,"name":"Duplicate"},
                {"season_number":2,"episode_number":7,"name":"Another duplicate"},
                {"season_number":2,"episode_number":8,"runtime":-1}
            ]
        }""")
        val season = CatalogParser.season(data, 2)
        assertEquals("https://image.tmdb.org/t/p/w342/second.jpg", season.poster)
        assertEquals(setOf(5, 8), season.episodes.keys)
        val fifth = season.episodes.getValue(5)
        assertEquals("Fifth", fifth.title)
        assertEquals("Summary", fifth.overview)
        assertEquals("https://image.tmdb.org/t/p/w300/frame.jpg", fifth.still)
        assertEquals(44, fifth.runtime)
        assertEquals("2025-02-08", fifth.airDate)
        assertEquals("", season.episodes.getValue(8).airDate)
        assertEquals("", season.episodes.getValue(8).still)
        assertNull(season.episodes.getValue(8).runtime)
    }

    @Test fun extractsCachedSeasonPostersAndSupportsEmptyOfflineSafeResults() {
        val show = JSONObject("""{"id":21,"name":"Example","seasons":[
            {"season_number":0,"poster_path":"/special.jpg"},
            {"season_number":2,"poster_path":null},{"season_number":-1,"poster_path":"/bad.jpg"}
        ]}""")
        assertEquals(mapOf(0 to "https://image.tmdb.org/t/p/w342/special.jpg"),
            CatalogParser.item(show, CatalogType.Tv)?.seasonPosters)
        assertTrue(CatalogParser.season(JSONObject("""{"season_number":0}"""), 0).episodes.isEmpty())
    }

    @Test fun crossProviderMatchRequiresUniqueSeriesWithSameTitleAndYear() {
        val metadata = Metadata("OMDb", "tt123", "Локальное имя", "A Show", 2004, MediaKind.Tv)
        val match = CatalogItem(CatalogRef(21, CatalogType.Tv), "Other display title", "A Show", date = "2004-01-03")
        val film = match.copy(ref = CatalogRef(22, CatalogType.Movie))
        val remake = match.copy(ref = CatalogRef(23, CatalogType.Tv), date = "2005-01-03")
        assertEquals(match.ref, matchEpisodeSeries(metadata, listOf(film, match, remake)))
        assertNull(matchEpisodeSeries(metadata, listOf(match, match.copy(ref = CatalogRef(24, CatalogType.Tv)))))
        assertNull(matchEpisodeSeries(metadata.copy(year = null), listOf(match)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsResponseForDifferentSeason() {
        CatalogParser.season(JSONObject("""{"season_number":9}"""), 2)
    }
}
