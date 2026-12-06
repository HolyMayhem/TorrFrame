package tv.torrserve.torrentsearch

import org.junit.Assert.*
import org.junit.Test
import tv.torrserve.torrentsearch.model.ReleaseMetadataParser

class ReleaseMetadataTest {
    @Test fun separatesSubtitleAndAudioEvidence() {
        val result = ReleaseMetadataParser.parse("Show S01E03 2160p WEB-DL HEVC 10-bit HDR10+ DDP 5.1 LostFilm ENG Subs RU")
        assertEquals("2160p", result.resolution)
        assertEquals(setOf("WEB-DL"), result.formats)
        assertEquals(setOf("HDR10+"), result.color)
        assertEquals(setOf("H.265"), result.videoCodecs)
        assertEquals(setOf("E-AC3"), result.audioCodecs)
        assertEquals(setOf("ru", "en"), result.audioLanguages)
        assertEquals(setOf("ru"), result.subtitleLanguages)
        val withoutAudio = ReleaseMetadataParser.parse("Русский фильм 2025 1080p Subs RU")
        assertTrue(withoutAudio.audioLanguages.isEmpty())
        assertNull(withoutAudio.bitDepth)
        assertTrue(withoutAudio.color.isEmpty())
    }

    @Test fun distinguishesSingleEpisodeRangesAndUnknownSeason() {
        val cases = listOf(
            Triple("S01E03", 1..1, setOf(3)), Triple("S01E01-E08", 1..1, (1..8).toSet()),
            Triple("S01-S03", 1..3, emptySet()), Triple("1x03", 1..1, setOf(3)),
            Triple("Season 2", 2..2, emptySet()), Triple("Сезон 2", 2..2, emptySet()),
            Triple("Серии 1–8", null, (1..8).toSet()), Triple("2 сезон, 5 серия", 2..2, setOf(5)),
            Triple("S01E03E07", 1..1, setOf(3, 7)), Triple("2024 1080p H.265 7.1", null, emptySet()),
        )
        for ((title, seasons, episodes) in cases) {
            val parsed = ReleaseMetadataParser.parse(title).scope
            assertEquals(title, seasons, parsed.seasons)
            assertEquals(title, episodes, parsed.episodes)
        }
        assertTrue(ReleaseMetadataParser.parse("S00E01").scope.special)
        assertTrue(ReleaseMetadataParser.parse("Complete Series").scope.completeSeries)
    }
}
