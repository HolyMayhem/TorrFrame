package tv.torrframe.features.library

import java.util.Locale

/** Parses relative paths only. A number without a label is usable only inside a known season. */
internal object EpisodeParser {
    data class Label(val season: Int?, val episodes: List<Int>, val show: String = "", val unlabelled: Boolean = false)

    private const val SEP = "[ ._-]*"
    private const val START = "(?<![\\p{L}\\p{N}])"
    private const val END = "(?![\\p{L}\\p{N}])"
    private const val EP = "e(?:pisodes?)?|сери(?:я|и)"

    private const val VERSION = "(?:v\\d{1,2})?"
    private val compact = Regex("${START}s(\\d{1,2})${SEP}((?:e\\d{1,3}(?:[ ._-]*e\\d{1,3})*)(?:-\\d{1,3})?)$VERSION$END", RegexOption.IGNORE_CASE)
    private val cross = Regex("$START(\\d{1,2})x(\\d{1,3})$VERSION$END", RegexOption.IGNORE_CASE)
    private val season = Regex("$START(?:season${SEP}|сезон${SEP}|s)(\\d{1,2})$END", RegexOption.IGNORE_CASE)
    private val episode = Regex("$START(?:$EP)$SEP(\\d{1,3}(?:[ ._-]*e\\d{1,3})*(?:-\\d{1,3})?)$VERSION$END", RegexOption.IGNORE_CASE)
    private val number = Regex("^(\\d{1,3})(?:-(\\d{1,3}))?(?:v\\d{1,2})?$", RegexOption.IGNORE_CASE)
    private val special = Regex("$START(?:specials?|спецвыпуск(?:и|ов)?)(?:$SEP(\\d{1,3}))?$END", RegexOption.IGNORE_CASE)
    private val exactSpecial = Regex("^(?:specials|спецвыпуски|специальные эпизоды)$", RegexOption.IGNORE_CASE)
    private val extra = Regex("$START(?:sample|trailer|bonus|extras|трейлер|бонус)$END", RegexOption.IGNORE_CASE)
    private val epNumber = Regex("\\d+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val releaseGroup = Regex("^\\s*(?:\\[[^]]{1,32}]\\s*)+")
    private val technology = Regex("^(?:\\d{3,4}[pi]|web|x26[45]|h26[45]|av1|hevc|hdr|bluray|bd|dvd|rus|eng)(?: |$)")

    fun parse(path: String): Label {
        val parts = path.split('/', '\\').filter(String::isNotBlank)
        val stem = parts.lastOrNull()?.substringBeforeLast('.') ?: return Label(null, emptyList())
        val folders = parts.dropLast(1).asReversed()
        val name = stem.trim()
        if (extra.containsMatchIn(name) || folders.any { extra.matches(it) }) return Label(null, emptyList())
        val paired = compact.find(name)
        val crossed = cross.find(name)
        val seasonInName = season.find(name)
        val episodeInName = episode.find(name)
        val specialInName = special.find(name)?.takeIf { it.groupValues[1].isNotEmpty() || it.value.equals(name, true) }
        val parent = folders.firstNotNullOfOrNull { folder ->
            season.find(folder)?.groupValues?.get(1)?.toInt() ?: if (exactSpecial.matches(folder.trim())) 0 else null
        }
        val seasonNumber = paired?.groupValues?.get(1)?.toInt() ?: crossed?.groupValues?.get(1)?.toInt()
            ?: seasonInName?.groupValues?.get(1)?.toInt() ?: if (specialInName != null) 0 else parent
        val bareNumber = number.matchEntire(name)
        val episodes = when {
            paired != null -> {
                val value = paired.groupValues[2]
                episodeNumbers(value)
            }
            crossed != null -> listOf(crossed.groupValues[2].toInt())
            episodeInName != null -> episodeNumbers(episodeInName.groupValues[1])
            specialInName != null -> listOfNotNull(specialInName.groupValues[1].toIntOrNull())
            bareNumber != null -> range(bareNumber.groupValues[1].toInt(), bareNumber.groupValues[2].toIntOrNull())
            else -> emptyList()
        }.filter { it > 0 }.distinct().sorted()
        val firstTag = listOfNotNull(paired, crossed, seasonInName, episodeInName, specialInName).minOfOrNull { it.range.first }
        val prefix = firstTag?.let { showKey(name.substring(0, it)) }.orEmpty()
        val show = prefix.ifBlank {
            folders.firstNotNullOfOrNull { folder ->
                if (exactSpecial.matches(folder.trim())) null
                else showKey(season.find(folder)?.let { folder.substring(0, it.range.first) } ?: folder)
                    .takeIf(String::isNotBlank)
            }.orEmpty()
        }
        return Label(seasonNumber, episodes, show, unlabelled = seasonNumber == null && bareNumber != null)
    }

    private fun episodeNumbers(value: String): List<Int> {
        val numbers = epNumber.findAll(value).map { it.value.toInt() }.toList()
        return if (numbers.size == 2 && Regex("-e?\\d+$", RegexOption.IGNORE_CASE).containsMatchIn(value)) range(numbers.first(), numbers.last()) else numbers
    }

    private fun range(first: Int, last: Int?): List<Int> =
        if (last != null && last - first in 0..30) (first..last).toList() else listOf(first)

    private fun showKey(value: String): String = value.replace(releaseGroup, "").lowercase(Locale.ROOT)
        .replace(separators, " ").trim().takeUnless { technology.containsMatchIn(it) || it.none(Char::isLetter) }.orEmpty()
}
