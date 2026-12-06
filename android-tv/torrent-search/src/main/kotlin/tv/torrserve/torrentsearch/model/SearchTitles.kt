package tv.torrserve.torrentsearch.model

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

internal object SearchTitles {
    private val spaces = Regex("[\\p{Z}\\p{Cc}\\p{Cf}]+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val marksOnLatin = Regex("(\\p{IsLatin})\\p{M}+")
    private val leadingGroup = Regex("^\\s*(?:\\[[^]]{1,40}]\\s*)+")
    private val releaseYear = Regex("^(?:18|19|20)[0-9]{2}(?: |$)")
    private val bracketedYear = Regex("[\\[(]((?:18|19|20)[0-9]{2})[)\\]]")
    private val episode = Regex("(?iu)\\b(?:s\\d{1,2}(?:e\\d{1,3})?|\\d{1,2}x\\d{1,3}|(?:season|episode|сезон|серия) \\d+)\\b")
    private val extras = Regex("(?iu)\\b(?:soundtrack|ost|trailer|трейлер|саундтрек|epub|audiobook|аудиокнига)\\b")

    fun bare(value: String, year: Int?): String {
        val cleaned = Normalizer.normalize(value, Normalizer.Form.NFC)
            .replace(spaces, " ").replace('’', '\'').replace('‘', '\'')
            .replace('“', '"').replace('”', '"').replace('–', '-').replace('—', '-')
            .trim().take(160).trimEnd()
        if (year == null) return cleaned
        val suffix = Regex("\\s+(?:\\($year\\)|\\[$year]|$year)$")
        return cleaned.replace(suffix, "").trimEnd(' ', '.', '-').ifBlank { cleaned }
    }

    fun withoutLatinAccents(value: String) = Normalizer.normalize(
        Normalizer.normalize(value, Normalizer.Form.NFD).replace(marksOnLatin, "$1"), Normalizer.Form.NFC
    )

    private fun words(value: String) = withoutLatinAccents(value).lowercase(Locale.ROOT)
        .replace('ё', 'е').replace(separators, " ").trim()

    class Matcher(private val target: SearchTarget) {
        private val names = listOf(target.title, target.originalTitle).map { words(bare(it, target.year)) }
            .filter(String::isNotBlank).distinct().sortedByDescending(String::length)

        fun accepts(result: TorrentResult): Boolean {
            if (result.mediaType != null && target.type != result.mediaType) return false
            val title = result.title.replace(leadingGroup, "")
            fun tail(segment: String): String? {
                val part = words(segment)
                return names.firstOrNull { part == it || part.startsWith("$it ") }
                    ?.let { part.removePrefix(it).trimStart() }
            }
            val tails = title.split('/', '|').mapNotNull(::tail).ifEmpty { listOfNotNull(tail(title)) }
            if (tails.isEmpty() || tails.any(extras::containsMatchIn)) return false
            if (target.type == MediaType.Movie && tails.any(episode::containsMatchIn)) return false
            val foundYear = result.releaseYear ?: tails.firstNotNullOfOrNull { releaseYear.find(it)?.value?.trim()?.toInt() }
                ?: bracketedYear.find(title)?.groupValues?.get(1)?.toInt()
            val expected = target.year ?: return true
            return foundYear == null || if (target.type == MediaType.Movie) abs(foundYear - expected) <= 1 else foundYear >= expected - 1
        }
    }
}
