package tv.torrframe.features.updates

internal data class ReleaseNoteLine(val text: String, val heading: Boolean = false)

private val headingMarker = Regex("""^#{1,6}\s+""")
private val bulletMarker = Regex("""^[-*+]\s+""")
private val inlineLink = Regex("""(?<!!)\[([^\[\]\n]+)]\([^()\s]+\)""")
private val image = Regex("""!\[[^\[\]\n]*]\([^()\s]+\)""")
private val inlineEmphasis = Regex("""\*\*([^*\n]+)\*\*|__([^_\n]+)__|`([^`\n]+)`""")

internal fun formatReleaseNotes(body: String): List<ReleaseNoteLine> = body.lineSequence().mapNotNull { raw ->
    val line = raw.trim()
    if (line.isBlank() || line.startsWith("```") || line == "---") return@mapNotNull null
    val isHeading = headingMarker.containsMatchIn(line)
    val text = headingMarker.replaceFirst(line, "")
        .replace(bulletMarker, "• ")
        .replace(image, "")
        .replace(inlineLink, "$1")
        .replace(inlineEmphasis) { match -> match.groupValues.drop(1).firstOrNull(String::isNotEmpty).orEmpty() }
        .trim()
    text.takeIf(String::isNotBlank)?.let { ReleaseNoteLine(it, isHeading) }
}.toList()
