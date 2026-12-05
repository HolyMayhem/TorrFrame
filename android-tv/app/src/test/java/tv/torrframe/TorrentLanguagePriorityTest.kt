package tv.torrframe

import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.TorrentSearchSettingsCodec
import tv.torrframe.features.search.TorznabParser
import tv.torrframe.phoneRemote.api.RemoteSettings
import tv.torrserve.torrentsearch.engine.TorrentSearchEngine
import tv.torrserve.torrentsearch.model.*
import tv.torrserve.torrentsearch.provider.SearchProvider

class TorrentLanguagePriorityTest {
    @Test fun recognizesReleaseLabelsWithoutInferringFromTheFilmName() {
        assertEquals(RussianRelease.Audio, RussianRelease.fromTitle("Film 1080p | Русская озвучка | ENG subs"))
        assertEquals(RussianRelease.Audio, RussianRelease.fromTitle("Film.1080p.Audio.RUS"))
        assertEquals(RussianRelease.Audio, RussianRelease.fromTitle("Фильм с русской озвучкой"))
        assertEquals(RussianRelease.Subtitles, RussianRelease.fromTitle("Film 1080p English Audio / RUS Subtitles"))
        assertEquals(RussianRelease.Subtitles, RussianRelease.fromTitle("Film | Субтитры: на русском"))
        assertEquals(RussianRelease.Release, RussianRelease.fromTitle("Film.1080p.RUS.ENG"))
        assertEquals(RussianRelease.Release, RussianRelease.fromTitle("Film [RU]"))
        assertEquals(RussianRelease.Unknown, RussianRelease.fromTitle("Русский ковчег / Russian Ark (2002) 1080p"))
        assertEquals(RussianRelease.Unknown, RussianRelease.fromTitle("Russian Doll S01E01 1080p"))
        assertEquals(RussianRelease.Unknown, RussianRelease.fromTitle("Film (Russia) 1080p"))
    }

    @Test fun languagePriorityIsAppliedBeforeSeedsAndSurvivesDeduplication() = runBlocking {
        fun result(title: String, seeds: Long, id: Int) = TorrentResult(
            "fixture", "Fixture", title, seeds = seeds, magnet = TorrentIdentity.magnet(id.toString().padStart(40, '0'))
        )
        val unknown = result("Film 1080p", 200, 1)
        val subs = result("Film 1080p | Русские субтитры", 70, 2)
        val audio = result("Film 720p", 10, 3)
        val release = result("Film 1080p [RUS]", 80, 4)
        val duplicate = result("Film 720p | Русская озвучка", 20, 3)
        val provider = object : SearchProvider {
            override val id = "fixture"
            override val name = "Fixture"
            override suspend fun search(query: String, type: MediaType) = listOf(unknown, subs, audio, release, duplicate)
        }
        val engine = TorrentSearchEngine(listOf(provider))
        val target = SearchTarget("Film")
        val ranked = engine.search(target).last().results
        assertEquals(listOf(audio.key, subs.key, release.key, unknown.key), ranked.map { it.key })
        assertEquals(20L, ranked.first().seeds)
        assertEquals(RussianRelease.Audio, ranked.first().russianRelease)
        val bySeeds = engine.search(target, TorrentSearchOptions(preferRussian = false)).last().results
        assertEquals(listOf(unknown.key, release.key, subs.key, audio.key), bySeeds.map { it.key })
    }

    @Test fun jackettRetainsRussianLanguageMetadataAcrossRepeatedAttributesAndDuplicates() {
        fun item(hash: String, seeds: Int, attributes: String) = """
            <item><title>Film 1080p</title><link>magnet:?xt=urn:btih:$hash</link>
                <torznab:attr name="seeders" value="$seeds"/>$attributes
            </item>
        """
        val audio = "a".repeat(40)
        val subs = "b".repeat(40)
        val page = TorznabParser.results("""
            <rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel>
                ${item(audio, 100, "")}
                ${item(audio, 10, """<torznab:attr name="audio_language" value="ru"/>
                    <torznab:attr name="audio_language" value="en"/>""")}
                ${item(subs, 20, """<torznab:attr name="subtitles" value="eng,rus"/>""")}
            </channel></rss>
        """.trimIndent())
        assertEquals(listOf(RussianRelease.Audio, RussianRelease.Subtitles), page.results.map { it.russianRelease })
        assertEquals(100, page.results.first().seeds)
    }

    @Test fun priorityDefaultsOnAndCanBeSavedFromPhoneRemote() {
        assertTrue(TorrentSearchSettingsCodec.decode("{}").preferRussian)
        val current = Settings(torrentSearch = TorrentSearchOptions(minSeeds = 5))
        val edited = RemoteSettings.edit(current, JSONObject().put("torrentSearch", JSONObject().put("preferRussian", false)))
        assertFalse(edited.torrentSearch.preferRussian)
        assertEquals(5L, edited.torrentSearch.minSeeds)
        val decoded = TorrentSearchSettingsCodec.decode(TorrentSearchSettingsCodec.encode(edited.torrentSearch))
        assertEquals(edited.torrentSearch, decoded)
        assertEquals(decoded, TorrentSearchOptions.rebase(decoded, current.torrentSearch, current.torrentSearch))
    }
}
