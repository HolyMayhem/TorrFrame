package tv.torrserve.torrentsearch.model

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

enum class MediaType { Movie, Series }
data class SearchAlias(val title: String, val language: String = "", val transliteration: Boolean = false)

data class SearchTarget(
    val title: String, val originalTitle: String = "", val year: Int? = null,
    val type: MediaType = MediaType.Movie, val tmdbId: Int? = null,
    val aliases: List<SearchAlias> = emptyList(), val seriesEndYear: Int? = null,
    val russianTitle: String = "", val englishTitle: String = "", val imdbId: String? = null,
) {
    internal data class QueryPlan(val primary: List<String>, val localized: String?, val alternate: String?, val dated: String?) {
        val all get() = primary + listOfNotNull(alternate, dated)
    }

    internal fun queryPlan(mode: SearchTitleMode, preferRussian: Boolean = true, languages: Set<String> = emptySet()): QueryPlan {
        val local = SearchTitles.bare(title, year)
        val original = SearchTitles.bare(originalTitle, year).ifBlank { local }
        fun languageTitle(explicit: String, language: String) = SearchTitles.bare(
            explicit.ifBlank { aliases.firstOrNull { it.language == language }?.title.orEmpty() }, year
        ).takeIf(String::isNotBlank)
        val russian = SearchTitles.bare(russianTitle, year).takeIf(String::isNotBlank)
            ?: local.takeIf(SearchTitles::usesCyrillic) ?: languageTitle("", "ru")
        val english = languageTitle(englishTitle, "en")
        fun List<String>.distinctTitles() = filter(String::isNotBlank).distinctBy { it.lowercase(Locale.ROOT) }
        val ordered = when (mode) {
            SearchTitleMode.Original -> listOf(original)
            SearchTitleMode.Russian -> listOf(russian ?: local.ifBlank { original })
            SearchTitleMode.Both -> if (languages.isEmpty()) {
                listOfNotNull(original, if (preferRussian) russian ?: local else local, english)
            } else {
                val preferred = listOfNotNull(russian?.takeIf { "ru" in languages }, english?.takeIf { "en" in languages })
                if (preferred.isEmpty()) listOf(original, local) else preferred + original
            }
        }
        val primary = ordered.distinctTitles().take(3)
        val alternateNames = when (mode) {
            SearchTitleMode.Original -> emptyList()
            SearchTitleMode.Russian -> aliases.filter { it.language == "ru" }.map { it.title }
            SearchTitleMode.Both -> listOf(local) + aliases
                .filter { languages.isEmpty() || it.language.isBlank() || it.language in languages }
                .sortedWith(compareByDescending<SearchAlias> { preferRussian && it.language == "ru" }
                    .thenByDescending { it.transliteration }).map { it.title }
        }
        val alternate = (alternateNames.map { SearchTitles.bare(it, year) } + primary.map(SearchTitles::withoutLatinAccents))
            .distinctTitles().firstOrNull { name -> primary.none { it.equals(name, ignoreCase = true) } }
        val dated = primary.firstOrNull()?.let { name -> year?.takeUnless { Regex("\\b$it\\b").containsMatchIn(name) }?.let { "$name $it" } }
        return QueryPlan(primary, russian?.takeIf { mode == SearchTitleMode.Both }, alternate, dated)
    }

    fun queries(mode: SearchTitleMode = SearchTitleMode.Both, preferRussian: Boolean = true,
        languages: Set<String> = emptySet()): List<String> = queryPlan(mode, preferRussian, languages).all
}
data class TorrentResult(val providerId: String, val providerName: String, val title: String,
    val seeds: Long? = null, val peers: Long? = null, val sizeBytes: Long? = null, val sizeText: String? = null,
    val magnet: String? = null, val torrentUrl: String? = null, val detailsUrl: String? = null,
    val trackers: Set<String> = setOf(providerName),
    val russianRelease: RussianRelease = RussianRelease.fromTitle(title),
    val mediaType: MediaType? = null, val releaseYear: Int? = null,
    val reportedRussianAudio: Boolean = false,
    val reportedHash: String? = null, val publishedAt: Long? = null,
    val sourceIds: Set<String> = setOf(providerId), val sourceNames: Set<String> = setOf(providerName),
    val alternateLinks: List<TorrentResult> = emptyList(),
    val titleMetadata: ReleaseMetadata = ReleaseMetadataParser.parse(title),
    val providerMetadata: ReleaseMetadata = ReleaseMetadata(),
    val fileMetadata: ReleaseMetadata? = null, val imdbId: String? = null) {
    private val reported = titleMetadata.prefer(providerMetadata)
    val release = fileMetadata?.let(reported::prefer) ?: reported
    val infoHash get() = magnet?.let(TorrentIdentity::hash) ?: TorrentIdentity.normalizeHash(reportedHash)
    val key get() = infoHash?.let { "hash:$it" } ?: "$providerId:${TorrentIdentity.web(torrentUrl) ?: TorrentIdentity.web(detailsUrl) ?: title}"
    val quality get() = release.quality
    // Only track metadata can set reportedRussianAudio. A release title supplies a hint.
    val russianPriority get() = when {
        "ru" in fileMetadata?.audioLanguages.orEmpty() || reportedRussianAudio && fileMetadata?.audioLanguages.isNullOrEmpty() -> RussianRelease.entries.size
        fileMetadata?.audioLanguages.isNullOrEmpty() && release.studios.isNotEmpty() && "ru" in release.audioLanguages ->
            maxOf(russianRelease, RussianRelease.Audio).ordinal
        fileMetadata?.audioLanguages?.isNotEmpty() == true && russianRelease == RussianRelease.Audio ->
            if ("ru" in release.subtitleLanguages) RussianRelease.Subtitles.ordinal else RussianRelease.Unknown.ordinal
        "ru" in release.subtitleLanguages -> maxOf(russianRelease, RussianRelease.Subtitles).ordinal
        else -> russianRelease.ordinal
    }
}
sealed interface TorrentLink {
    data class Magnet(val value: String) : TorrentLink
    data class FileUrl(val value: String, val headers: Map<String, String> = emptyMap()) : TorrentLink {
        override fun toString() = "FileUrl"
    }
}
enum class SourcePhase {
    Waiting, Searching, Complete, Empty, Partial,
    AuthenticationRequired, AccessRestricted, InvalidResponse, TimedOut, Unavailable, Unsupported;

    val hasProblem get() = when (this) {
        Waiting, Searching, Complete, Empty -> false
        else -> true
    }
}
data class SourceState(val id: String, val name: String, val phase: SourcePhase = SourcePhase.Waiting,
    val count: Int = 0, val issue: SourcePhase? = null) {
    val answered get() = phase == SourcePhase.Complete || phase == SourcePhase.Empty || phase == SourcePhase.Partial
}
data class SearchSnapshot(val results: List<TorrentResult> = emptyList(), val sources: List<SourceState> = emptyList(),
    val hiddenByFilters: Int = 0) {
    val searching get() = sources.any { it.phase == SourcePhase.Waiting || it.phase == SourcePhase.Searching }
}
object TorrentIdentity {
    private val v1Hex = Regex("[0-9a-f]{40}", RegexOption.IGNORE_CASE)
    private val v1Base32 = Regex("[a-z2-7]{32}", RegexOption.IGNORE_CASE)
    private val v2Hex = Regex("[0-9a-f]{64}", RegexOption.IGNORE_CASE)

    fun hash(magnet: String): String? {
        if (!magnet.startsWith("magnet:?", true)) return null
        val topics = magnet.substringAfter('?').split('&').mapNotNull { part ->
            if (!part.substringBefore('=').equals("xt", true)) null else runCatching {
                URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
            }.getOrNull()
        }
        return topics.firstNotNullOfOrNull { it.takeIf { topic -> topic.startsWith("urn:btih:", true) }?.drop(9)?.let(::v1) }
            ?: topics.firstNotNullOfOrNull { it.takeIf { topic -> topic.startsWith("urn:btmh:1220", true) }
                ?.drop(13)?.takeIf(v2Hex::matches)?.lowercase(Locale.ROOT) }
    }

    private fun v1(value: String): String? {
        if (v1Hex.matches(value)) return value.lowercase(Locale.ROOT)
        if (!v1Base32.matches(value)) return null
        var bits = 0
        var buffer = 0
        val bytes = mutableListOf<Int>()
        value.uppercase(Locale.ROOT).forEach { char ->
            buffer = (buffer shl 5) or "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(char)
            bits += 5
            if (bits >= 8) {
                bits -= 8
                bytes += (buffer shr bits) and 255
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return bytes.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun normalizeHash(value: String?): String? = value?.trim()?.let { hash ->
        v1(hash) ?: hash.takeIf(v2Hex::matches)?.lowercase(Locale.ROOT)
            ?: hash.takeIf { it.startsWith("1220", true) }?.drop(4)?.takeIf(v2Hex::matches)?.lowercase(Locale.ROOT)
    }

    fun magnet(hash: String, title: String = ""): String? = normalizeHash(hash)?.let { canonical ->
        val topic = if (canonical.length == 40) "btih:$canonical" else "btmh:1220$canonical"
        "magnet:?xt=urn:$topic&dn=${encode(title)}" +
            listOf("udp://tracker.opentrackr.org:1337/announce","udp://open.demonii.com:1337/announce","udp://tracker.torrent.eu.org:451/announce")
                .joinToString("") { "&tr=${encode(it)}" }
    }
    fun web(value: String?): String? = value?.takeIf { runCatching { val u = URI(it); u.scheme in setOf("http", "https") && !u.host.isNullOrBlank() && u.userInfo == null }.getOrDefault(false) }
    fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
object VideoQuality {
    fun from(title: String): String = ReleaseMetadataParser.parse(title).quality.replace("HDR10", "HDR")
}
