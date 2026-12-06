package tv.torrserve.torrentsearch

import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.model.*

class MultilingualTitlesTest {
    private val target = SearchTarget("Паразиты", "Gisaengchung", 2019,
        englishTitle = "Parasite", russianTitle = "Паразиты",
        aliases = listOf(SearchAlias("기생충", "ko")), imdbId = "tt6751668")

    @Test fun keepsInternationalLocalizedAndOriginalNamesInBoundedPlan() {
        assertEquals(listOf("Gisaengchung", "Паразиты", "Parasite", "기생충", "Gisaengchung 2019"), target.queries())
        assertEquals(listOf("Parasite", "Gisaengchung", "Паразиты", "Parasite 2019"), target.queries(languages = setOf("en")))
        assertEquals(listOf("Gisaengchung", "Gisaengchung 2019"), target.queries(SearchTitleMode.Original))
    }

    @Test fun validatesEnglishAndAlternateNamesWithoutAdmittingRemakesAndSequels() {
        val matcher = SearchTitles.Matcher(target)
        fun accepts(title: String) = matcher.accepts(TorrentResult("test", "test", title))
        assertTrue(accepts("Parasite.2019.1080p"))
        assertTrue(accepts("기생충.2019.2160p"))
        assertFalse(accepts("Parasite.1982.1080p"))
        assertFalse(accepts("Parasite 2.2019.1080p"))
    }
}
