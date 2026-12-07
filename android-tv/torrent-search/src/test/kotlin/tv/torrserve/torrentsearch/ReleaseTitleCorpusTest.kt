package tv.torrserve.torrentsearch

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import tv.torrserve.torrentsearch.model.ReleaseMetadataParser

@RunWith(Parameterized::class)
class ReleaseTitleCorpusTest(private val title: String, private val field: String, private val expected: String) {
    @Test fun recognizesReleaseEvidence() {
        val metadata = ReleaseMetadataParser.parse(title)
        val actual = when (field) {
            "studio" -> metadata.studios.sorted().joinToString("|")
            "audio" -> metadata.audioLanguages.sorted().joinToString("|")
            "subtitle" -> metadata.subtitleLanguages.sorted().joinToString("|")
            "subtitles" -> metadata.hasSubtitles?.toString().orEmpty()
            "format" -> metadata.formats.sorted().joinToString("|")
            "color" -> metadata.color.sorted().joinToString("|")
            "editions" -> metadata.editions.sorted().joinToString("|")
            "video" -> metadata.videoCodecs.sorted().joinToString("|")
            "codec" -> metadata.audioCodecs.sorted().joinToString("|")
            "resolution" -> metadata.resolution.orEmpty()
            "bits" -> metadata.bitDepth?.toString().orEmpty()
            "channels" -> metadata.channels.sorted().joinToString("|")
            "season" -> metadata.scope.seasonNumbers.sorted().joinToString("|")
            "episode" -> metadata.scope.episodes.sorted().joinToString("|")
            "special" -> metadata.scope.special.toString()
            "seasonPack" -> metadata.scope.completeSeason.toString()
            "seriesPack" -> metadata.scope.completeSeries.toString()
            "translation" -> metadata.translations.sorted().joinToString("|")
            "dual" -> metadata.dualAudio.toString()
            else -> error("Unknown fixture field: $field")
        }
        assertEquals(title, expected, actual)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{index} {1}: {0}")
        fun cases(): List<Array<String>> = """
            studio§LostFilm§Slow Horses S03E02 1080p WEB-DL [LOST.FILM]
            studio§NewStudio§Severance.S02E03.1080p.New-Studio
            studio§HDRezka Studio§Fallout S01 1080p [ХДРЕЗКА]
            studio§Red Head Sound§Oppenheimer (2023) BDRip [Red-Head.Sound]
            studio§Кубик в Кубе§Community.S03E16.XviD.[kubik&ko]
            studio§Кураж-Бамбей§The Big Bang Theory 720p Кураж Бамбей
            studio§AniLibria§Синяя тюрьма S02E03 [Ani.Libria.TV]
            studio§Amedia§Наследники 1080p Амедиа
            studio§TVShows§Andor S02E03 TVShows
            studio§Jaskier|LostFilm§Dark.1080p.[LostFilm+JASKIER]
            studio§AlexFilm§The Bear 720p Alex-Film
            studio§BaibaKo§Castle.S06E08.Baiba.Ko
            studio§IdeaFilm§The Rookie S01 IdeaFilm
            studio§ColdFilm§Reacher 1080p Cold_Film
            studio§LE-Production§Peacemaker S02E06 LE.Production
            studio§Студийная Банда§Dandadan [Studio Band]
            studio§AniDUB§Frieren S01E07 [Ани-Даб]
            studio§AniStar§Магическая битва Ani-Star
            studio§AnimeVost§Chainsaw Man S01 Anime.Vost
            studio§AniMaunt§Solo Leveling AniMaunt 1080p
            studio§AniFilm§Evangelion 720p Ani.Film
            studio§AnimeReactor§Paprika BDRip [AnimeReactor]
            studio§SHIZA Project§Mushishi SHIZA.PROJECT
            studio§Reanimedia§Your Name (2016) BluRay Реанимедиа
            studio§Ancord§Bleach 720p [Анкорд]
            studio§MiraiDub§Bocchi the Rock Mirai-Dub
            studio§Flarrow Films§The Flash S05 flarrow.films
            studio§ViruseProject§Sherlock.Вirus [Viruse.Project]
            studio§NovaFilm§Heroes S03 Nova-Film
            studio§Novamedia§Loki 2160p Nova.Media
            studio§Ozz TV§Fargo S02 Ozz.tv
            studio§Ultradox§From S01 Ultradox
            studio§SoftBox§Queen of Tears Софт-Бокс
            studio§XDUB Dorama§Crash Landing On You X-DUB Dorama
            studio§Сыендук§Rick and Morty S01E08 SYENDUK
            studio§Кравец§House M.D. Студия.Кравец
            studio§Сербин§The Thing BDRip Ю. Сербин
            studio§Володарский§RoboCop REMUX Л.Володарский
            studio§§TV Shows Studio Discussion (2024) 720p
            studio§§The Adventures of Jaskier (2022) 1080p WEB-DL
            studio§§Кравец. Документальный фильм
            studio§§Coldfilmschool 720p
            studio§§The Netflix Effect 2021 BluRay
            audio§ru§Stalker (1979) 1080p RUS
            audio§en§Barry.S04E02.720p.ENG
            audio§de§Das Boot.1080p.German.Audio
            audio§de§Babylon Berlin HDTV GER
            audio§en|ru§Tenet 2160p Audio: RUS + ENG
            audio§ja|ru§Drive My Car [1080p] JPN RUS
            audio§ko§Decision to Leave 1080p Audio KOR
            audio§zh§In the Mood for Love BDRip ZHO
            audio§uk§Памфір 720p Так Треба Продакшн
            audio§uk§Dune 1080p Цікава Ідея
            audio§§Тихий Дон 1080p
            audio§§Русский урок (2010) 1080p
            audio§§The English Patient (1996) 1080p
            audio§§Russian Doll 1080p Subs RUS
            audio§§M / Dual Audio / WEBRip
            subtitle§en|ru§Arrival 1080p Subs RUS+ENG
            subtitle§de§Metropolis BluRay German Subs
            subtitle§ja§Tokyo Story 720p Subtitles: JPN
            subtitle§§Animation WEBRip no subs
            subtitles§false§Авторский фильм 720p без субтитров
            subtitles§true§Pather Panchali 1080p Subs
            subtitles§§Paris Texas 720p
            format§WEB-DL§Pilot.WEB.DL.1080p
            format§WEBRip§Weekend web-rip x264
            format§BluRay|REMUX§Ocean Blu-Ray REMUX 2160p
            format§BDRip§Ida.BD-Rip
            format§DVD§The Crowd DVD-Rip
            format§CAMRip§Screening HDcam
            format§TS§Preview HDTS
            format§§A TS Eliot Story (2024) 1080p
            color§HDR10+§Dune.2160p.HDR10+
            color§HDR10§Film 4K HDR10
            color§DV|HDR10§A Story 2160p Dolby.Vision HDR10
            color§HLG§BBC Earth 2160p HLG
            color§SDR§Archive 1080p SDR conversion
            color§§HDR: A Photographer’s Guide (2021) 1080p
            color§§Ordinary 720p WEBRip
            editions§3D|IMAX§Feature 1080p IMAX 3D
            editions§Director’s Cut§Kingdom of Heaven Director's Cut BDRip
            editions§Extended§The Fellowship of the Ring Extended Cut
            editions§§3D Printing (2020) 1080p WEB-DL
            resolution§2160p§Memento UHD HEVC
            resolution§1080p§Festival 1080i HDTV
            resolution§§4K Wildlife Preservation (2025) WEB-DL
            video§H.264§Concert 1080p x264
            video§H.265§Hike HEVC 10bit
            video§AV1§Hike AV1 2160p
            video§VP9§Concert VP9
            bits§12§Animation 2160p 12-bit HEVC
            bits§§Movie 12 Monkeys
            channels§7.1§Concert TrueHD 7.1
            codec§Dolby Atmos|E-AC3§Movie DDP Atmos 5.1
            codec§DTS-HD MA§Movie DTS-HD.MA 7.1
            codec§DTS-HD§Movie DTS-HD 5.1
            codec§FLAC§Concert 720p FLAC
            dual§true§Metropolis 720p Dual-Audio
            translation§author§Кино 1080p Авторский перевод
            translation§multi§Кино 1080p MVO
            translation§dual§Кино 1080p двухголосый
            translation§dub§Кино 1080p дубляж
            season§1|3§Archive S01E03 S03E09
            episode§3|9§Archive S01E03 S03E09
            season§2|3|4§Archive S02-S04
            episode§5|6|7§Archive S03E05–E07
            episode§4|9§Archive S02E04E09
            episode§2§The White Lotus S03E02 (2025) 1080p WEB-DL
            episode§6§Archive episode 6
            season§§Archive episode 6
            special§true§Archive S00E03
            seasonPack§true§Archive S02 Season Pack
            seriesPack§true§Archive все сезоны
        """.trimIndent().lineSequence().map { row ->
            val (field, expected, title) = row.split('§', limit = 3)
            arrayOf(title, field, expected)
        }.toList()
    }
}
