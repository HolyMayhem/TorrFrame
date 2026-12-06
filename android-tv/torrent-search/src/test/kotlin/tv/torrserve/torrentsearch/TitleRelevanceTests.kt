package tv.torrserve.torrentsearch

import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.model.*

class TitleRelevanceTests {
    private val bunny = SearchTarget("Большой Бак Банни", "Big Buck Bunny", 2008, aliases = listOf(
        SearchAlias("BBB", "en"), SearchAlias("Big Buck", "en"), SearchAlias("Большой кролик Бак", "ru"),
        SearchAlias("Биг Бак Банни", "ru"), SearchAlias("Bolshoy Bak Banni")
    ))
    private val pioneer = SearchTarget("Пионер Один", "Pioneer One", 2010, MediaType.Series, seriesEndYear = 2011)
    private data class Match(val family: String, val target: SearchTarget, val title: String, val expected: Boolean,
        val type: MediaType? = null, val year: Int? = null)
    @Test fun fortyLabeledTitlesWithTrustedCatalogMetadata() {
        val french = SearchTarget("Прибытие поезда", "L’Arrivée d’un train en gare de La Ciotat", 1896, aliases=listOf(SearchAlias("L’Arrivée", "fr")))
        val fixtures = listOf(
            Match("alternate",bunny,"Big Buck Bunny 2008 1080p",true),
            Match("alternate",bunny,"BBB (2008) 1080p",true),
            Match("alternate",bunny,"Big Buck (2008) BDRip",true),
            Match("alternate",bunny,"Big Duck Bunny 2008 1080p",false),
            Match("translations",bunny,"Большой Бак Банни (2008) BDRip",true),
            Match("translations",bunny,"Большой кролик Бак (2008) DVDRip",true),
            Match("translations",bunny,"Большой Зай / Big Buck Bunny (2008) BDRip",true),
            Match("translations",bunny,"Большой кролик Бен (2008)",false),
            Match("transliteration",bunny,"Биг Бак Банни (2008) BDRip",true),
            Match("transliteration",bunny,"Bolshoy Bak Banni (2008) BDRip",true),
            Match("transliteration",bunny,"Биг Дак Банни (2008)",false),
            Match("diacritics",french,"L'Arrivee d'un train en gare de La Ciotat (1896) 1080p",true),
            Match("diacritics",french,"L'Arrivée (1896) WEBRip",true),
            Match("diacritics",french,"L’Arrivée d’un train en gare de Marseille (1896)",false),
            Match("suffix",bunny,"Big Buck Bunny Open Movie Project 1080p",true),
            Match("suffix",bunny,"Big Buck Bunny Returns 2008 BDRip",false),
            Match("suffix",bunny,"Big Buck Bunny Trailer 2008",false),
            Match("suffix",bunny,"Big Buck Bunny Re-encoded from OST demonstration",true),
            Match("prefix",bunny,"[Blender] [1080p] Big Buck Bunny (2008)",true),
            Match("prefix",bunny,"1080p WEBRip Big Buck Bunny (2008)",true),
            Match("prefix",bunny,"(WEB-DL) Big Buck Bunny (2008)",true),
            Match("prefix",bunny,"Animation collection Big Buck Bunny and others (2008)",false),
            Match("year",bunny,"Big.Buck.Bunny.2008.1080p",true),
            Match("year",bunny,"Big Buck Bunny [2008] 1080p",true),
            Match("year",bunny,"Big Buck Bunny WEBRip [2008]",true),
            Match("year",bunny,"Big Buck Bunny 2009 release 1080p",true),
            Match("same-name",bunny,"Big Buck Bunny (2015) BDRip",false),
            Match("same-name",bunny,"Big Buck Bunny WEBRip 2015",false),
            Match("same-name",bunny,"Big Buck Bunny (2015) BDRip",false,year=2015),
            Match("same-name",bunny,"Big Buck Bunny (2009) BDRip",false),
            Match("same-name",bunny,"Big Buck Bunny 1080p",false),
            Match("series",pioneer,"Pioneer One S01",true),
            Match("series",pioneer,"Pioneer One Season 1 Complete",true),
            Match("series",pioneer,"Pioneer One S01E02 (2011)",true),
            Match("series",pioneer,"Pioneer One 1x03 2011",true),
            Match("series",pioneer,"Pioneer One S01E02 1080p",false,MediaType.Movie),
            Match("series",pioneer,"The Pioneer Woman One-Stop S01E02",false),
            Match("series",pioneer,"Pioneer One S01E02 (2024)",false),
            Match("series",bunny,"Big Buck Bunny S01E02 (2008)",false),
            Match("series",pioneer,"S01E01 Pioneer One 720p",true)
        )
        assertEquals(40, fixtures.size)
        val mismatches = fixtures.filter { q ->
            SearchTitles.Matcher(q.target).accepts(TorrentResult("fixture", "fixture", q.title,
                mediaType = q.type, releaseYear = q.year)) != q.expected
        }
        // An identical title without any year cannot be reliably disambiguated.
        assertEquals(listOf("Big Buck Bunny 1080p"), mismatches.map { it.title })
    }

    @Test fun unrecognizedAliasesAndUnrelatedSuffixesAreRejected() {
        val matcher = SearchTitles.Matcher(bunny.copy(aliases = emptyList()))
        assertFalse(matcher.accepts(TorrentResult("fixture", "fixture", "Big Buck 2008 1080p")))
        assertFalse(matcher.accepts(TorrentResult("fixture", "fixture", "Big Buck Bunny Returns 2008")))
        assertTrue(matcher.accepts(TorrentResult("fixture", "fixture", "Big Buck Bunny (Peach): 720p Stereo OGG")))
    }

    @Test fun explicitCatalogYearTakesPrecedenceAndOngoingSeriesAllowLaterEpisodes() {
        assertFalse(SearchTitles.Matcher(bunny).accepts(TorrentResult("fixture", "fixture",
            "Big Buck Bunny 2008 1080p", releaseYear = 2009)))
        val episode = TorrentResult("fixture", "fixture", "Pioneer One S07E01 (2024)")
        assertFalse(SearchTitles.Matcher(pioneer).accepts(episode))
        assertTrue(SearchTitles.Matcher(pioneer.copy(seriesEndYear = null)).accepts(episode))
    }
}
