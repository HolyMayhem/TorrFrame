package tv.torrframe.features.updates

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONArray
import tv.torrframe.core.network.Http

/** The official update channel is fixed; user settings cannot redirect APK downloads. */
object AppReleases {
    const val REPOSITORY = "HolyMayhem/TorrFrame"
    const val URL = "https://github.com/$REPOSITORY/releases"

    fun isNewer(tag: String, installed: String): Boolean =
        compare(tag, installed)?.let { it > 0 } == true

    internal fun compare(first: String, second: String): Int? {
        val candidate = parts(first) ?: return null
        val current = parts(second) ?: return null
        for (index in 0 until maxOf(candidate.size, current.size)) {
            val comparison = candidate.getOrElse(index) { 0L }.compareTo(current.getOrElse(index) { 0L })
            if (comparison != 0) return comparison
        }
        return 0
    }

    private fun parts(value: String): List<Long>? {
        val version = value.removePrefix("v")
        if (!version.matches(Regex("[0-9]+(?:\\.[0-9]+)*"))) return null
        return version.split('.').map { it.toLongOrNull() ?: return null }
    }
}

internal const val UPDATE_FIXTURE_ORIGIN = "http://127.0.0.1:8769"
internal const val MAX_UPDATE_BYTES = 256L * 1024 * 1024

data class UpdateAsset(
    val url: String,
    val digest: String,
    val version: String,
    val title: String,
    val publishedAt: String,
    val notes: String,
    val size: Long,
)

internal enum class ReleaseIssue { MissingApk, MissingDigest, TooLarge, Invalid }
internal class InvalidRelease(val issue: ReleaseIssue) : IllegalArgumentException()

internal fun selectUpdate(release: JSONObject, installed: String, fixture: Boolean = false): UpdateAsset? {
    if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
    val tag = release.getString("tag_name")
    if (!AppReleases.isNewer(tag, installed)) return null
    val assets = release.getJSONArray("assets")
    val eligibleName = Regex("""torrframe-(?:universal-)?v?[0-9]+(?:\.[0-9]+)*(?:-universal)?\.apk""", RegexOption.IGNORE_CASE)
    val candidates = (0 until assets.length()).map(assets::getJSONObject).filter {
        it.optString("state") == "uploaded" && eligibleName.matches(it.optString("name"))
    }
    val selected = candidates.filter { it.optString("name").contains("universal", true) }
        .ifEmpty { candidates }.singleOrNull() ?: throw InvalidRelease(ReleaseIssue.MissingApk)
    val digest = selected.optString("digest")
    if (!Regex("sha256:[0-9a-fA-F]{64}").matches(digest)) throw InvalidRelease(ReleaseIssue.MissingDigest)
    val size = selected.optLong("size")
    if (size > MAX_UPDATE_BYTES) throw InvalidRelease(ReleaseIssue.TooLarge)
    val url = selected.getString("browser_download_url")
    val origin = if (fixture) UPDATE_FIXTURE_ORIGIN else AppReleases.URL
    if (url != "$origin/download/$tag/${selected.getString("name")}") {
        throw InvalidRelease(ReleaseIssue.Invalid)
    }
    return UpdateAsset(url, digest.removePrefix("sha256:").lowercase(), tag,
        release.optString("name", tag).take(200), release.optString("published_at").take(32),
        release.optString("body").take(65_536), size)
}

internal fun nextUpdateCheck(now: Long, lastAttempt: Long, lastSuccess: Long, retryAt: Long): Long {
    if (lastAttempt <= 0 || lastAttempt > now) return now
    return if (lastSuccess == lastAttempt) lastSuccess + 24 * 60 * 60 * 1000L else retryAt
}

internal fun autoCheckDue(now: Long, lastAttempt: Long, lastSuccess: Long, retryAt: Long): Boolean =
    now >= nextUpdateCheck(now, lastAttempt, lastSuccess, retryAt)

internal fun UpdateAsset.savedRelease(): String = JSONObject()
    .put("tag_name", version).put("name", title).put("published_at", publishedAt).put("body", notes)
    .put("assets", JSONArray().put(JSONObject().put("name", url.substringAfterLast('/'))
        .put("state", "uploaded").put("digest", "sha256:$digest").put("size", size).put("browser_download_url", url)))
    .toString()

internal fun UpdateAsset.sameArchive(other: UpdateAsset?) =
    other != null && version == other.version && url == other.url && digest == other.digest && size == other.size

internal suspend fun fetchLatestRelease(http: Http, repository: String, fixture: Boolean = false): JSONObject = withContext(Dispatchers.Default) {
    val base = if (fixture && repository == AppReleases.REPOSITORY) UPDATE_FIXTURE_ORIGIN else "https://api.github.com"
    val request = Request.Builder().url("$base/repos/$repository/releases/latest")
        .header("Accept", "application/vnd.github+json").header("User-Agent", "TorrFrame").build()
    JSONObject(http.bytes(request, "GitHub", limit = 512 * 1024).toString(Charsets.UTF_8))
}
