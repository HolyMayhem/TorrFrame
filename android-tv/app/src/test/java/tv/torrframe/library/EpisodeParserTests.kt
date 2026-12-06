package tv.torrframe.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.models.TorrentFile
import tv.torrframe.features.library.EpisodeParser
import tv.torrframe.features.library.SeasonGroupingCache
import tv.torrframe.features.player.completedEpisode

class EpisodeParserTests {
    @Test fun recognizesFilenameAndFolderConventions() {
        val expected = mapOf(
            "Series.S01E03.mkv" to (1 to listOf(3)),
            "S02E05.Series.mkv" to (2 to listOf(5)),
            "Series.s03e12.1080p.mkv" to (3 to listOf(12)),
            "Series.2x04.mkv" to (2 to listOf(4)),
            "Series.Season.03.Episode.07.mkv" to (3 to listOf(7)),
            "Series Season 2 Episode 4.mkv" to (2 to listOf(4)),
            "Сериал.Сезон.2.Серия.5.mkv" to (2 to listOf(5)),
            "Сериал [Сезон 3] [Серия 8].mkv" to (3 to listOf(8)),
            "Сериал/Season 2/03.mkv" to (2 to listOf(3)),
            "Сериал/Сезон 4/Серия 06.mkv" to (4 to listOf(6)),
            "Series/S05/E02.mkv" to (5 to listOf(2)),
            "Series.S01E01E02.mkv" to (1 to listOf(1, 2)),
            "Series.S00E01.mkv" to (0 to listOf(1)),
            "Series/Season 8/[1080p]/Series.S03E01-E03.mkv" to (3 to listOf(1, 2, 3)),
            "Series/Season 2/Audio/Internal/E07.mkv" to (2 to listOf(7)),
            "Series\\Specials\\Special 4.mkv" to (0 to listOf(4)),
            "Сериал_Сезон-6_Серия-9.mp4" to (6 to listOf(9)),
        )
        expected.forEach { (path, label) ->
            val result = EpisodeParser.parse(path)
            assertEquals(path, label.first, result.season)
            assertEquals(path, label.second, result.episodes)
        }
    }

    @Test fun avoidsUnlabeledNumbersAndTechnicalTags() {
        listOf("1923.2023.2160p.H.265.AV1.EAC3.5.1.v2.mkv", "Series.720p.1280x720.7.1.mkv",
            "9-1-1.mkv", "Special Edition.2001.mkv", "Series.S01E01.sample.mkv").forEach { path ->
            val label = EpisodeParser.parse(path)
            assertNull(path, label.season)
            assertTrue(path, label.episodes.isEmpty())
        }
        val unknown = EpisodeParser.parse("Series/Season 2/2024.1080p.mkv")
        assertEquals(2, unknown.season)
        assertTrue(unknown.episodes.isEmpty())
    }

    @Test fun sortsAndPreservesEveryVideoAndShowsHistoryWithoutCountingDuplicateVersions() = runBlocking {
        val files = listOf(
            file(10, "Series.S10E01.mp4"), file(11, "Series.S02E10.mkv"),
            file(12, "Series.Season 2 Episode 2.mkv", watched = 100),
            file(13, "Series/S02/E02.alt.mkv"), file(14, "Series/S02/E01E02.mkv"),
            file(15, "Series/S02/1080p extras.mkv"), file(16, "Unknown.1080p.mkv"),
            file(17, "Series.S00E03.mkv"), file(18, "cover.png"),
        )
        val result = SeasonGroupingCache().group("fixture", files)
        assertEquals(listOf(0, 2, 10, null), result.groups.map { it.number })
        assertEquals(files.filter { it.isVideo }.map { it.id }.toSet(),
            result.groups.flatMap { it.entries }.map { it.file.id }.toSet())
        val season = result.groups[1]
        assertEquals(listOf(14, 12, 13, 11), season.entries.map { it.file.id })
        assertEquals(3, season.episodeCount)
        assertEquals(1, season.watchedCount)
        assertEquals(1f / 3, season.progress, .0001f)
    }

    @Test fun infersOnlyForOneCompatibleSeasonInTheSameTorrent() = runBlocking {
        val cache = SeasonGroupingCache()
        val files = listOf(file(1, "Series S01E01.mkv"), file(2, "Series E02.mkv"),
            file(3, "Other E03.mkv"), file(4, "Series E03.mkv", hash = "other"),
            file(6, "Series/02.mkv"), file(7, "Series/300.mkv"))
        val result = cache.group("fixture", files)
        assertEquals(setOf(1, 2, 6), result.groups.first().entries.map { it.file.id }.toSet())
        assertEquals(setOf(3, 4, 7), result.groups.last().entries.map { it.file.id }.toSet())
        val mixed = cache.group("fixture", files + file(5, "Series S02E01.mkv"))
        assertNull(mixed.groups.first { g -> g.entries.any { it.file.id == 2 } }.number)
    }

    @Test fun continuesAcrossSeasonsAndPrefersLastChosenVersion() = runBlocking {
        val current = file(1, "Series.S01E09E10.mkv", watched = 100)
        val next = file(2, "Series/Season 2/01.mkv", watched = 40, updatedAt = 1)
        val duplicate = file(3, "Series.S02E01.alt.mkv")
        val unrelated = file(4, "Other.S02E01.mkv")
        val specials = file(5, "Series.S00E01.mkv")
        val cache = SeasonGroupingCache()
        val group = cache.group("fixture", listOf(specials, unrelated, next, duplicate, current))
        assertEquals(next, group.nextAfter(current, false))
        assertEquals(next, group.continueWatching(false))
        val partial = current.copy(position = 45)
        val updated = cache.group("fixture", listOf(specials, unrelated, next, duplicate, partial))
        assertEquals(partial, updated.continueWatching(false))
        assertEquals(45L, updated.continueWatching(false)?.position)
    }

    @Test fun stopsForGapsOverlapsUnknownsAndUnchosenVersions() = runBlocking {
        val current = file(1, "Series S01E01E02.mkv")
        val scenarios = listOf(
            listOf(file(2, "Series S01E04.mkv")),
            listOf(file(2, "Series S01E02E03.mkv")),
            listOf(file(2, "Series S02E01.mkv"), file(3, "Series/Season 1/Unnumbered.mkv")),
            listOf(file(2, "Series S01E03.mkv"), file(3, "Series S01E03 other.mkv")),
            listOf(file(2, "Other S02E01.mkv"), file(3, "Series S00E01.mkv")),
            listOf(file(2, "Series S03E01.mkv")),
        )
        val cache = SeasonGroupingCache()
        scenarios.forEach { alternatives ->
            assertNull(alternatives.toString(), cache.group("fixture", alternatives + current).nextAfter(current, false))
        }
        assertFalse(completedEpisode(10_000, 30_000))
        assertFalse(completedEpisode(0, 0))
        assertTrue(completedEpisode(29_900, 30_000))
    }

    @Test fun projectsHundredsOfEpisodesAndRefreshesOnlyTheirProgress() = runBlocking {
        val files = (1..5).flatMap { season -> (1..100).map { ep ->
            file(season * 1000 + ep, "Series/Season $season/E$ep.mkv")
        } }.reversed()
        val cache = SeasonGroupingCache()
        val first = cache.group("fixture", files)
        assertEquals(500, first.groups.sumOf { it.episodeCount })
        assertEquals((1..100).toList(), first.groups.first().entries.map { it.label.episodes.single() })
        val updated = cache.group("fixture", files.map {
            if (it.id == 1001) it.copy(position = 100, duration = 100, updatedAt = 3) else it
        })
        assertEquals(1, updated.groups.first().watchedCount)
        assertEquals(1001, updated.lastPlayed?.id)
        assertEquals(1002, updated.continueWatching(false)?.id)
    }

    @Test fun groupingIsOnlyOfferedForMeaningfullyDifferentEpisodeFiles() = runBlocking {
        val cache = SeasonGroupingCache()
        suspend fun canGroup(vararg paths: String, knownSeries: Boolean = false) =
            cache.group("fixture", paths.mapIndexed { index, path -> file(index, path) }).canGroupBySeasons(knownSeries)

        assertFalse(canGroup("Movie.1080p.mkv"))
        assertFalse(canGroup("Movie.Original.mkv", "Movie.Dubbed.mkv"))
        assertFalse(canGroup("Series.S01E01E02.mkv", knownSeries = true))
        assertFalse(canGroup("Series.S01E01E02.mkv", "Series.S01E01E02.Dubbed.mkv"))
        assertFalse(canGroup("Series.S01E01.mkv", "Series.S01E01.Dubbed.mkv", knownSeries = true))
        assertFalse(canGroup("Movie.CD1.mkv", "Movie.CD2.mkv"))
        assertFalse(canGroup("Movie.Episode 1.mp4", "Movie.Episode 1.Dubbed.mp4"))
        assertTrue(canGroup("Мультфильм.Серия.1.mp4", "Мультфильм.Серия.2.mp4", "Мультфильм.Серия.3.mp4"))
        assertTrue(canGroup("Cartoon.S01E01.mkv", "Cartoon.S01E02.mkv", "Cartoon.S01E03.mkv"))
        assertTrue(canGroup("Сериал.Сезон.1.Серия.8.mkv", "Сериал.Сезон.2.Серия.1.mkv"))
        assertTrue(canGroup("Series/Season 1/A.mkv", "Series/Season 2/B.mkv", knownSeries = true))
        assertFalse(canGroup("Movie/Season 1/A.mkv", "Movie/Season 2/B.mkv"))
    }

    private fun file(id: Int, path: String, watched: Long = 0, updatedAt: Long = if (watched > 0) 10 else 0,
        hash: String = "fixture") =
        TorrentFile(id, path, 800, hash = hash, position = watched, duration = if (watched > 0) 100 else 0,
            updatedAt = updatedAt)
}
