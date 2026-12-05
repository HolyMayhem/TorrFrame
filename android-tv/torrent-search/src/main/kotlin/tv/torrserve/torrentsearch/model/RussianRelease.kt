package tv.torrserve.torrentsearch.model

/** Search providers expose release labels, not the media file's actual tracks. */
enum class RussianRelease {
    Unknown, Release, Subtitles, Audio;

    companion object {
        private const val language = "(?<![\\p{L}\\p{N}])(?:ru|rus|russian|рус|русск(?:ий|ая|ие|ом|ой|ими))(?![\\p{L}\\p{N}])"
        private const val separator = "[ ._:=\\[(-]+"
        private const val audio = "(?:audio|dub(?:bed)?|дубляж|аудио(?:дорожк(?:а|и|ой))?|озвучк(?:а|и|ой)|перевод)"
        private const val subtitles = "(?:subs?|subtitles?|субтитр(?:ы|ов|ами)|суб)"

        private val russian = Regex(language, RegexOption.IGNORE_CASE)
        private val russianAudio = labeled(audio)
        private val russianSubtitles = labeled(subtitles)
        private val dubbing = Regex(
            "(?iu)\\b(?:LostFilm|HDRezka|Кураж[ ._-]+Бамбей|Кубик в кубе|дублированный перевод|профессиональный многоголосый)\\b"
        )
        private val releaseFormat = Regex("(?iu)\\b(?:480p|720p|1080p|2160p|4k|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray|bdrip|hdtv)\\b")
        private val languageTag = Regex("[\\[(|]\\s*$language(?=[ ._/+,-]*(?:en|eng)?\\s*(?:$|\\]|\\)|\\|))", RegexOption.IGNORE_CASE)

        fun fromTitle(title: String): RussianRelease = when {
            russianAudio.containsMatchIn(title) || dubbing.containsMatchIn(title) -> Audio
            russianSubtitles.containsMatchIn(title) -> Subtitles
            languageTag.containsMatchIn(title) ||
                releaseFormat.find(title)?.let { russian.find(title, it.range.last + 1) != null } == true -> Release
            else -> Unknown
        }

        fun fromLanguages(audio: String, subtitles: String, release: String): RussianRelease = when {
            russian.containsMatchIn(audio) -> Audio
            russian.containsMatchIn(subtitles) -> Subtitles
            russian.containsMatchIn(release) -> Release
            else -> Unknown
        }

        private fun labeled(label: String) = Regex(
            "(?<![\\p{L}\\p{N}])$label(?![\\p{L}\\p{N}])$separator(?:на )?$language|$language$separator$label(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE
        )
    }
}
