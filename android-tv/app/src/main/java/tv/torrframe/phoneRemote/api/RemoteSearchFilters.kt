package tv.torrframe.phoneRemote.api

import org.json.JSONArray
import org.json.JSONObject
import tv.torrserve.torrentsearch.model.ReleaseFacet
import tv.torrserve.torrentsearch.model.ReleaseFilters
import tv.torrserve.torrentsearch.model.ReleaseSort
import tv.torrserve.torrentsearch.model.TorrentSearchOptions

internal fun releaseFilters(args: JSONObject): Pair<ReleaseFilters, ReleaseSort> {
    val facets = args.optJSONObject("facets") ?: JSONObject()
    val values = facets.keys().asSequence().associate { key ->
        val facet = ReleaseFacet.valueOf(key)
        val rows = facets.getJSONArray(key)
        require(rows.length() <= 100)
        facet to (0 until rows.length()).map { index ->
            rows.getString(index).also { require(it.length in 1..96) }
        }.toSet()
    }
    fun threshold(name: String, max: Long) = if (args.isNull(name)) null else {
        val number = args.get(name)
        require(number is Number && number.toDouble() == number.toLong().toDouble())
        number.toLong().also { require(it in 1..max) }
    }
    val min = threshold("minBytes", TorrentSearchOptions.MAX_BYTES)
    val max = threshold("maxBytes", TorrentSearchOptions.MAX_BYTES)
    require(min == null || max == null || min <= max)
    return ReleaseFilters(values, min, max, threshold("minSeeds", 10_000)) to
        ReleaseSort.valueOf(args.optString("sort", ReleaseSort.Recommended.name))
}

internal fun Map<ReleaseFacet, List<String>>.facetsJson() = JSONObject().also { json ->
    forEach { (facet, values) -> json.put(facet.name, JSONArray(values.take(100))) }
}
