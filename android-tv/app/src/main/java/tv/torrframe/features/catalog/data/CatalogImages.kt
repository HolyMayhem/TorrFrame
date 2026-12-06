package tv.torrframe.features.catalog.data

import org.json.JSONObject
import tv.torrframe.core.network.PosterLanguage
import tv.torrframe.features.catalog.domain.CatalogParser
import tv.torrframe.features.catalog.domain.objects
import tv.torrframe.features.catalog.domain.text

internal object CatalogImages {
    fun requestedLanguages(locale: String, original: String = "") = listOf(
        locale.substringBefore('-'), "ru", "en", original, "null",
    ).filter(String::isNotBlank).distinct().joinToString(",")

    fun choose(payload: JSONObject, locale: String, preference: PosterLanguage, original: String) {
        val images = payload.optJSONObject("images") ?: return
        fun choosePath(key: String, fallback: String) {
            select(images, key, locale, preference, original, payload.text(fallback))?.let { payload.put(fallback, it) }
        }
        choosePath("posters", "poster_path")
        choosePath("backdrops", "backdrop_path")
        // The raw collection is unnecessary once a URL is selected for this locale and preference.
        payload.remove("images")
    }

    private fun select(
        images: JSONObject, kind: String, locale: String, preference: PosterLanguage,
        original: String, fallback: String,
    ): String? {
        val local = locale.substringBefore('-')
        val first = when (preference) {
            PosterLanguage.Auto -> local
            PosterLanguage.Russian -> "ru"
            PosterLanguage.English -> "en"
            PosterLanguage.Original -> original.ifBlank { local }
            PosterLanguage.Unspecified -> ""
        }
        val priorities = (listOf(first, local) + listOfNotNull(original.takeIf(String::isNotBlank)) + listOf("en", ""))
            .distinct()
        val rows = images.optJSONArray(kind).objects().filter {
            CatalogParser.image(it.text("file_path"), "w342").isNotBlank()
        }
        fun rank(row: JSONObject) = priorities.indexOf(row.text("iso_639_1")).takeIf { it >= 0 } ?: priorities.size
        return rows.filter { rank(it) < priorities.size }.minWithOrNull(
            compareBy<JSONObject>(::rank)
                .thenByDescending { it.optInt("width", 0).coerceIn(0, 2048) >= if (kind == "posters") 500 else 780 }
                .thenByDescending { it.optDouble("vote_average", 0.0).takeIf(Double::isFinite) ?: 0.0 }
                .thenByDescending { it.optInt("vote_count", 0) }
                .thenByDescending { it.optInt("width", 0) }
                .thenBy { it.text("file_path") },
        )?.text("file_path") ?: fallback.takeIf(String::isNotBlank) ?: rows.firstOrNull()?.text("file_path")
    }
}
