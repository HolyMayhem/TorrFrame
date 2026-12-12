package tv.torrframe.core.models

import org.json.JSONArray
import org.json.JSONObject

enum class MediaKind { Movie, Tv }
data class TorrentFile(val id: Int, val path: String, val size: Long,
    val hash: String = "", val source: String = "Manual",
    val position: Long = 0, val duration: Long = 0, val updatedAt: Long = 0, val serverAddress: String = "") {
    val extension: String? get() {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return null
        return name.substring(dot + 1).lowercase().takeIf(fileExtension::matches)
    }
    val isVideo get() = extension in videoExtensions
    val watchedFraction get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f).let { if (it >= .95f) 1f else it } else 0f
    fun json() = JSONObject().put("id", id).put("path", path).put("length", size)
        .put("hash", hash).put("source", source).put("position", position).put("duration", duration)
        .put("watchedFraction", watchedFraction).put("updatedAt", updatedAt)
}
private val fileExtension = Regex("[\\p{L}\\p{N}_+-]{1,24}")
private val videoExtensions = setOf("mkv", "mp4", "avi", "m4v", "mov", "ts", "m2ts", "webm", "mpg", "mpeg")

data class Torrent(val hash: String, val title: String, val files: List<TorrentFile>)
data class Metadata(
    val provider: String, val id: String, val title: String, val originalTitle: String,
    val year: Int?, val kind: MediaKind, val overview: String = "", val poster: String = "",
    val backdrop: String = "", val rating: Double = 0.0, val genres: String = "", val runtime: Int = 0
) {
    fun json() = JSONObject().put("provider", provider).put("id", id).put("title", title)
        .put("originalTitle", originalTitle).put("year", year).put("kind", kind.name)
        .put("overview", overview).put("poster", poster).put("backdrop", backdrop)
        .put("rating", rating).put("genres", genres).put("runtime", runtime)
    companion object {
        fun from(j: JSONObject) = Metadata(j.getString("provider"), j.getString("id"),
            j.getString("title"), j.optString("originalTitle"), j.optInt("year").takeIf { it > 0 },
            MediaKind.valueOf(j.getString("kind")), j.optString("overview"), j.optString("poster"),
            j.optString("backdrop"), j.optDouble("rating", 0.0), j.optString("genres"), j.optInt("runtime"))
    }
}
enum class MetadataBinding { Automatic, Catalog, Manual }

data class LibraryItem(val hash: String, val sourceTitle: String, val addedAt: Long,
    val metadata: Metadata? = null, val files: List<TorrentFile> = emptyList(),
    val position: Long = 0, val duration: Long = 0, val lastFileId: Int = 0,
    val torrentHashes: List<String> = listOf(hash), val lastFileHash: String = hash,
    val metadataBinding: MetadataBinding = MetadataBinding.Automatic) {
    val title get() = metadata?.title ?: sourceTitle
    val inProgress get() = position > 30_000 && (duration <= 0 || position < duration * 0.95)
}
fun JSONObject.torrent(): Torrent {
    val hash = getString("hash").lowercase()
    require(hash.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))) { "Invalid torrent identity" }
    return Torrent(hash, optString("title").ifBlank { optString("name", "Torrent") }, optJSONArray("file_stats").files())
}
fun JSONArray?.files(): List<TorrentFile> = if (this == null) emptyList() else
    (0 until length()).map { getJSONObject(it).let { j -> TorrentFile(j.getInt("id"), j.getString("path"), j.optLong("length")) } }

/** A display projection only; torrents and playback records retain their original identities. */
fun List<LibraryItem>.groupedLibrary(): List<LibraryItem> = groupBy { item ->
    item.metadata?.takeIf { it.id.isNotBlank() }?.let {
        val provider = if (it.provider.equals("CUB", true)) "TMDB" else it.provider.uppercase(java.util.Locale.ROOT)
        "$provider:${it.kind}:${it.id}"
    } ?: "hash:${item.hash}"
}.values.map { members ->
    val first = members.minWith(compareBy<LibraryItem> { it.addedAt }.thenBy { it.hash })
    val files = members.flatMap { it.files }
    val recent = files.filter { it.updatedAt > 0 }.maxByOrNull { it.updatedAt }
    first.copy(addedAt = members.maxOf { it.addedAt }, files = files,
        torrentHashes = members.map { it.hash },
        position = recent?.position ?: first.position, duration = recent?.duration ?: first.duration,
        lastFileId = recent?.id ?: first.lastFileId, lastFileHash = recent?.hash ?: first.hash)
}.sortedByDescending { it.addedAt }
