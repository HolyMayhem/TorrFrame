package tv.torrserve.torrentsearch.model

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

internal object SearchTitles {
    private val spaces = Regex("[\\p{Z}\\p{Cc}\\p{Cf}]+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val marksOnLatin = Regex("(\\p{IsLatin})\\p{M}+")
    private val cyrillic = Regex("\\p{IsCyrillic}")
    private val leadingGroups = Regex("^\\s*(?:\\[[^]]{1,40}]\\s*)+")
    private const val YEAR = "(?:18|19|20)[0-9]{2}"
    private const val EPISODE = "(?:s\\d{1,2}(?:e\\d{1,3})?|e\\d{1,3}|\\d{1,2}x\\d{1,3}|(?:seasons?|episodes?|сезон(?:ы)?|сери[яи])(?: \\d+|\\d+| one| complete))"
    private const val TECH = "(?:[2348]k|[1-9]\\d{2,3}[pi]|\\d{3,4}x\\d{3,4}|(?:web|hd|dvd|bd|uhd) ?(?:dl|rip)|web|(?:blu ?ray|hdtv|hddvd|hdr|sdr|hevc|hdrip|remux|dvd|bd|h[ .]26[45]|[xv]26[45]|av1|xvid|divx|theora|ogg|ogv|mp4|mkv|avi|iso|pal|ntsc|surround|stereo|re encoded|redux|proper|eof|wvga|источник))"
    private val prefix = Regex("^(?:$TECH|$EPISODE)(?: +|$)")
    private val episode = Regex("(?<![\\p{L}\\p{N}])$EPISODE(?![\\p{L}\\p{N}])")
    private val year = Regex("(?<![\\p{L}\\p{N}])($YEAR)(?![\\p{L}\\p{N}])")
    private val bracketedYear = Regex("[\\[(]($YEAR)[)\\]]")
    private val firstTail = Regex("^(?:$YEAR|$TECH|$EPISODE|open movie project|tv series|complete|полн(?:ый|ая) сезон|аудио|рус|rus|russian|multi)(?: |$)")
    private val parenthetical = Regex("\\(\\s*[\\p{L}][\\p{L} ._-]{0,20}\\s*\\)")
    private val extras = Regex("\\b(?:soundtrack|ost|trailer|трейлер|саундтрек|epub|audiobook|аудиокнига)\\b")
    private val encodeNote = Regex("\\b(?:re encoded|encoded|remuxed) from ost\\b")

    fun bare(value: String, year: Int?): String {
        val cleaned = Normalizer.normalize(value, Normalizer.Form.NFC)
            .replace(spaces, " ").replace('’', '\'').replace('‘', '\'')
            .replace('“', '"').replace('”', '"').replace('–', '-').replace('—', '-')
            .trim().take(160).trimEnd()
        if (year == null) return cleaned
        val suffix = Regex("[\\s._-]+(?:\\($year\\)|\\[$year]|$year)$")
        return cleaned.replace(suffix, "").trimEnd(' ', '.', '-', '_').ifBlank { cleaned }
    }

    fun withoutLatinAccents(value: String) = Normalizer.normalize(
        Normalizer.normalize(value, Normalizer.Form.NFD).replace(marksOnLatin, "$1"), Normalizer.Form.NFC
    )

    fun usesCyrillic(value: String) = cyrillic.containsMatchIn(value)

    private fun words(value: String) = withoutLatinAccents(value).lowercase(Locale.ROOT)
        .replace('ё', 'е').replace(separators, " ").trim()

    private fun stripPrefix(value: String): String {
        var rest = value
        while (true) {
            val part = prefix.find(rest) ?: return rest
            rest = rest.substring(part.value.length)
        }
    }

    class Matcher(private val target: SearchTarget) {
        private val names = (listOf(target.title, target.originalTitle, target.russianTitle, target.englishTitle) + target.aliases.map { it.title })
            .map { words(bare(it, target.year)) }.filter(String::isNotBlank).distinct().sortedByDescending(String::length)

        private data class Tail(val text: String, val episodePrefix: Boolean)
        private fun tail(segment: String): Tail? {
            val remaining = segment.replace(leadingGroups, "")
            val normalized = words(remaining)
            val bare = stripPrefix(normalized)
            for (part in listOf(normalized, bare).distinct()) {
                val episodePrefix = part != normalized && episode.containsMatchIn(normalized.removeSuffix(part))
                for (name in names) {
                    if (part == name) return Tail("", episodePrefix)
                    if (!part.startsWith("$name ")) continue
                    val suffix = part.removePrefix("$name ")
                    if (firstTail.containsMatchIn(suffix)) return Tail(suffix, episodePrefix)
                    // A production note in parentheses can precede a technical suffix.
                    val withoutNote = stripPrefix(words(remaining.replace(parenthetical, " ")))
                    if (withoutNote.startsWith("$name ") && firstTail.containsMatchIn(withoutNote.removePrefix("$name "))) {
                        return Tail(suffix, episodePrefix)
                    }
                }
            }
            return null
        }

        fun accepts(result: TorrentResult): Boolean {
            if (result.mediaType != null && target.type != result.mediaType) return false
            if (target.imdbId != null && result.imdbId != null &&
                target.imdbId.removePrefix("tt").trimStart('0') != result.imdbId.removePrefix("tt").trimStart('0')) return false
            val title = result.title
            val tails = title.split('/', '|').mapNotNull(::tail).ifEmpty { listOfNotNull(tail(title)) }
            if (tails.isEmpty() || tails.any { extras.containsMatchIn(it.text.replace(encodeNote, "")) }) return false
            val isEpisode = tails.any { it.episodePrefix || episode.containsMatchIn(it.text) }
            if (target.type == MediaType.Movie && isEpisode) return false
            val expected = target.year ?: return true
            val explicitYear = result.releaseYear
            if (explicitYear != null) return explicitYear == expected
            val foundYear = tails.firstNotNullOfOrNull { year.find(it.text)?.groupValues?.get(1)?.toInt() }
                ?: bracketedYear.find(title)?.groupValues?.get(1)?.toInt() ?: return true
            if (foundYear == expected) return true
            if (target.type == MediaType.Series && isEpisode) return foundYear >= expected &&
                (target.seriesEndYear == null || foundYear <= target.seriesEndYear)
            // A labeled release date can differ from a film's production year.
            return target.type == MediaType.Movie && abs(foundYear - expected) == 1 &&
                tails.any { it.text.contains(Regex("\\b$foundYear release\\b")) }
        }
    }
}
