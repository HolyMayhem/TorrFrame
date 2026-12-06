package tv.torrframe.features.catalog.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.network.PosterLanguage

class CatalogImagesTest {
    private fun payload() = JSONObject("""
      {"poster_path":"/default.jpg","backdrop_path":"/default-back.jpg","images":{
        "posters":[
          {"iso_639_1":"en","file_path":"/en.jpg","width":780,"vote_average":8.0},
          {"iso_639_1":"ru","file_path":"/ru-small.jpg","width":120,"vote_average":9.0},
          {"iso_639_1":"ru","file_path":"/ru.jpg","width":780,"vote_average":6.0},
          {"iso_639_1":"ja","file_path":"/ja.jpg","width":580,"vote_average":4.0},
          {"iso_639_1":null,"file_path":"/untagged.jpg","width":780,"vote_average":5.0}
        ],
        "backdrops":[{"iso_639_1":null,"file_path":"/back.jpg","width":1280}]
      }}
    """.trimIndent())

    @Test fun followsSelectedLocaleAndUsesDisplaySizedImage() {
        val expected = mapOf(PosterLanguage.Auto to "/ru.jpg", PosterLanguage.Russian to "/ru.jpg",
            PosterLanguage.English to "/en.jpg", PosterLanguage.Original to "/ja.jpg",
            PosterLanguage.Unspecified to "/untagged.jpg")
        for ((preference, path) in expected) {
            val payload = payload()
            CatalogImages.choose(payload, "ru-RU", preference, "ja")
            assertEquals(path, payload.getString("poster_path"))
            assertEquals("/back.jpg", payload.getString("backdrop_path"))
            assertFalse(payload.has("images"))
        }
    }

    @Test fun retainsDefaultPathWhenCollectionHasNoValidImage() {
        val payload = JSONObject("""{"poster_path":"/default.jpg","images":{"posters":[{"file_path":"../wrong"}]}}""")
        CatalogImages.choose(payload, "ru-RU", PosterLanguage.Original, "ko")
        assertEquals("/default.jpg", payload.getString("poster_path"))
        assertEquals("ru,en,ko,null", CatalogImages.requestedLanguages("ru-RU", "ko"))
    }
}
