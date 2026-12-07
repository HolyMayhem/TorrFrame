package tv.torrserve.torrentsearch.model

data class ReleaseEpisodes(
    val seasons: IntRange? = null,
    val episodes: Set<Int> = emptySet(),
    val completeSeason: Boolean = false,
    val completeSeries: Boolean = false,
    val special: Boolean = false,
    val seasonNumbers: Set<Int> = seasons?.toSet().orEmpty(),
)

data class ReleaseMetadata(
    val resolution: String? = null,
    val formats: Set<String> = emptySet(),
    val videoCodecs: Set<String> = emptySet(),
    val bitDepth: Int? = null,
    val color: Set<String> = emptySet(),
    val editions: Set<String> = emptySet(),
    val audioLanguages: Set<String> = emptySet(),
    val audioCodecs: Set<String> = emptySet(),
    val channels: Set<String> = emptySet(),
    val translations: Set<String> = emptySet(),
    val studios: Set<String> = emptySet(),
    val subtitleLanguages: Set<String> = emptySet(),
    val hasSubtitles: Boolean? = null,
    val scope: ReleaseEpisodes = ReleaseEpisodes(),
    val dualAudio: Boolean = false,
) {
    val quality get() = (listOfNotNull(resolution) + formats + color).joinToString(" · ")
    val details get() = (videoCodecs + listOfNotNull(bitDepth?.let { "$it-bit" }) + editions + audioCodecs + channels + listOfNotNull("Dual Audio".takeIf { dualAudio }))
        .joinToString(" · ")

    fun merge(other: ReleaseMetadata) = copy(
        resolution = resolution ?: other.resolution, formats = formats + other.formats,
        videoCodecs = videoCodecs + other.videoCodecs, bitDepth = bitDepth ?: other.bitDepth,
        color = color + other.color, editions = editions + other.editions,
        audioLanguages = audioLanguages + other.audioLanguages, audioCodecs = audioCodecs + other.audioCodecs,
        channels = channels + other.channels, translations = translations + other.translations,
        studios = studios + other.studios, subtitleLanguages = subtitleLanguages + other.subtitleLanguages,
        hasSubtitles = if (hasSubtitles == true || other.hasSubtitles == true) true else hasSubtitles ?: other.hasSubtitles,
        scope = if (scope == ReleaseEpisodes()) other.scope else scope, dualAudio = dualAudio || other.dualAudio,
    )

    fun prefer(observed: ReleaseMetadata) = merge(observed).copy(
        resolution = observed.resolution ?: resolution, videoCodecs = observed.videoCodecs.ifEmpty { videoCodecs },
        bitDepth = observed.bitDepth ?: bitDepth, color = observed.color.ifEmpty { color },
        audioLanguages = observed.audioLanguages.ifEmpty { audioLanguages },
        audioCodecs = observed.audioCodecs.ifEmpty { audioCodecs }, channels = observed.channels.ifEmpty { channels },
        subtitleLanguages = observed.subtitleLanguages.ifEmpty { subtitleLanguages },
        hasSubtitles = observed.hasSubtitles ?: hasSubtitles,
    )
}

/** Release labels are hints. Empty fields represent unknown file characteristics. */
object ReleaseMetadataParser {
    private fun token(pattern: String) = Regex("(?<![\\p{L}\\p{N}])(?:$pattern)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    private fun rules(vararg values: Pair<String, String>) = values.map { (label, pattern) -> label to token(pattern) }
    private fun List<Pair<String, Regex>>.find(title: String) =
        mapNotNullTo(linkedSetOf()) { (label, regex) -> label.takeIf { regex.containsMatchIn(title) } }

    private val resolutions = rules("2160p" to "2160p|4k|uhd", "1440p" to "1440p", "1080p" to "1080[pi]", "720p" to "720p", "480p" to "480p")
    private val formats = rules("WEB-DL" to "web[ ._-]?dl", "WEBRip" to "web[ ._-]?rip", "BluRay" to "blu[ ._-]?ray",
        "BDRip" to "bd[ ._-]?rip", "REMUX" to "remux", "HDTV" to "hdtv", "DVD" to "dvd(?:[ ._-]?(?:rip|scr|5|9))?",
        "CAMRip" to "cam[ ._-]?rip|hdcam", "TS" to "telesync|hdts|ts(?=[ ._-]+(?:rip|x26[45]|aac))")
    private val video = rules("H.264" to "[hx][ ._-]?264|avc", "H.265" to "[hx][ ._-]?265|hevc", "AV1" to "av1", "VP9" to "vp9")
    private val color = rules("HDR10+" to "hdr10\\+", "HDR10" to "hdr10(?!\\+)", "HDR" to "hdr",
        "HLG" to "hlg", "DV" to "dv|dolby[ ._-]+vision", "SDR" to "sdr")
    private val editions = rules("IMAX" to "imax", "3D" to "3d", "Extended" to "extended(?:[ ._-]+cut)?",
        "Director’s Cut" to "director['’]?s[ ._-]+cut", "Unrated" to "unrated", "Theatrical" to "theatrical[ ._-]+cut")
    private val bits = token("(8|10|12)[ ._-]*bit")
    private val audio = rules("AC3" to "(?<!e[ ._-])ac[ ._-]?3|dd(?!\\+)",
        "E-AC3" to "e[ ._-]?ac[ ._-]?3|ddp|dd\\+", "AAC" to "aac", "DTS" to "dts(?![ ._-]+hd)",
        "DTS-HD MA" to "dts[ ._-]+hd[ ._-]+ma", "DTS-HD" to "dts[ ._-]+hd(?![ ._-]+ma)",
        "TrueHD" to "true[ ._-]?hd", "Dolby Atmos" to "(?:dolby[ ._-]+)?atmos",
        "FLAC" to "flac", "Opus" to "opus")
    private val channels = token("2\\.0|5\\.1|7\\.1")
    private val voices = rules("LostFilm" to "lost[ ._-]?film", "NewStudio" to "new[ ._-]?studio",
        "Red Head Sound" to "red[ ._-]*head[ ._-]*sound", "Кубик в Кубе" to "кубик[ ._-]+в[ ._-]+кубе",
        "Кураж-Бамбей" to "кураж[ ._-]+бамбе[йя]", "AniLibria" to "ani[ ._-]?libria|анилибрия",
        "HDRezka Studio" to "hd[ ._-]?rezka(?:[ ._-]+studio)?|хдрезка", "Amedia" to "amedia|амедиа",
        "TVShows" to "tvshows", "Jaskier" to "jaskier", "AlexFilm" to "alex[ ._-]?film",
        "BaibaKo" to "baiba[ ._-]?ko", "IdeaFilm" to "idea[ ._-]?film", "ColdFilm" to "cold[ ._-]?film",
        "LE-Production" to "le[ ._-]*production", "Студийная Банда" to "студийная[ ._-]+банда|studio[ ._-]*band",
        "AniDUB" to "ani[ ._-]*dub|ани[ ._-]*даб", "AniStar" to "ani[ ._-]*star",
        "AnimeVost" to "anime[ ._-]*vost|аниме[ ._-]*вост", "AniMaunt" to "ani[ ._-]*maunt",
        "AniFilm" to "ani[ ._-]*film", "AnimeReactor" to "anime[ ._-]*reactor",
        "SHIZA Project" to "shiza[ ._-]*project|шиза[ ._-]+проджект", "Reanimedia" to "re[ ._-]*animedia|реанимедиа",
        "Ancord" to "ancord|анкорд", "MiraiDub" to "mirai[ ._-]*dub",
        "Flarrow Films" to "flarrow[ ._-]*films", "ViruseProject" to "viruse[ ._-]*project",
        "Novamedia" to "nova[ ._-]*media", "NovaFilm" to "nova[ ._-]*film",
        "Ozz TV" to "ozz[ ._-]*tv", "Ultradox" to "ultra[ ._-]*dox",
        "SoftBox" to "soft[ ._-]*box|софт[ ._-]*бокс", "XDUB Dorama" to "x[ ._-]*dub[ ._-]+dorama",
        "Сыендук" to "сыендук|syenduk", "Кравец" to "студия[ ._-]+кравец|kravets[ ._-]+studio",
        "Сербин" to "ю(?:рий)?[ ._-]+сербин|yuri[ ._-]+serbin",
        "Володарский" to "л(?:еонид)?[ ._-]+володарский",
        "Кубик в Кубе" to "kubik[ ._-]+v[ ._-]+kube|kubik[ ._-]*&[ ._-]*ko",
        "Red Head Sound" to "рэ[дт][ ._-]+хед[ ._-]+саунд",
        "Українська студія «Так Треба Продакшн»" to "так[ ._-]+треба[ ._-]+продакшн",
        "Цікава Ідея" to "цікава[ ._-]+ідея")
    private val translations = rules("dub" to "dubbed|дубляж|дублированный", "multi" to "mvo|мво|многоголос(?:ый|ая)",
        "dual" to "dvo|дво|двухголос(?:ый|ая)", "single" to "svo|одноголос(?:ый|ая)", "author" to "авторский[ ._-]+перевод")
    private val languages = rules("ru" to "ru|rus|russian|рус(?:ский)?", "en" to "en|eng|english|англ(?:ийский)?",
        "ja" to "ja|jpn|japanese|японский", "ko" to "ko|kor|korean|корейский", "zh" to "zh|chi|zho|chinese|китайский",
        "es" to "es|spa|spanish|испанский", "fr" to "fr|fre|fra|french|французский", "de" to "de|ger|deu|german|немецкий",
        "it" to "it|ita|italian|итальянский", "uk" to "uk|ukr|ukrainian|украинский", "pt" to "pt|por|portuguese|португальский")
    private val titleLanguages = rules("ru" to "rus", "en" to "eng",
        "ja" to "jpn", "ko" to "kor", "zh" to "zho|chi", "es" to "spa", "fr" to "fra|fre", "de" to "deu|ger",
        "it" to "ita", "uk" to "ukr", "pt" to "por")
    private val ukrainianStudios = setOf("Українська студія «Так Треба Продакшн»", "Цікава Ідея")
    private const val languageTokens = "ru|rus|russian|рус(?:ский)?|en|eng|english|англ(?:ийский)?|ja|jpn|japanese|японский|ko|kor|korean|корейский|zh|chi|zho|chinese|китайский|es|spa|spanish|испанский|fr|fre|fra|french|французский|de|ger|deu|german|немецкий|it|ita|italian|итальянский|uk|ukr|ukrainian|украинский|pt|por|portuguese|португальский"
    private const val tracks = "[ ._:+/-]+(?:$languageTokens)(?=[^\\p{L}\\p{N}]|$)"
    private val subtitles = token("(?:sub(?:s|titles)?|субтитры)((?:$tracks)*)|(?:($languageTokens)[ ._-]+(?:subs|subtitles|субтитры)(?!$tracks))")
    private val audioTag = token("(?:audio|озвучка|аудио)((?:$tracks)+)|(?:($languageTokens)[ ._-]+(?:audio|озвучка|аудио))")
    private val dualAudio = token("dual[ ._-]+audio")
    private val noSubs = token("no[ ._-]+subs|без[ ._-]+субтитров")
    private val releaseTail = token("\\d{3,4}[pi]|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray|bd[ ._-]?rip|hdtv|remux|dvd[ ._-]?rip|s\\d{1,2}e\\d{1,3}")
    private val season = token("(?:s(?:eason)?|сезон)[ ._-]*(\\d{1,2})(?:[ ._]*[-–—][ ._]*(?:s|season|сезон)?[ ._]*(\\d{1,2}))?(?=e\\d|[^\\p{L}\\p{N}]|$)")
    private val compact = Regex("(?i)(?<![\\p{L}\\p{N}])s(\\d{1,2})e(\\d{1,3})((?:[ ._]*[-–—]?[ ._]*e\\d{1,3}|[-–—]\\d{1,3})*)(?![\\p{L}\\p{N}])")
    private val cross = token("(\\d{1,2})x(\\d{1,3})")
    private val suffixSeason = token("(\\d{1,2})[ ._-]+(?:season|сезон)")
    private val episode = token("(?:episodes?|eps?|e|серии?|серия|эпизод)[ ._-]*(\\d{1,3})(?:[ ._]*[-–—][ ._]*(?:e[ ._]*)?(\\d{1,3}))?")
    private val suffixEpisode = token("(\\d{1,3})[ ._-]+(?:episode|серия|эпизод)")
    private val seasonPack = token("complete[ ._-]+season|season[ ._-]+pack|полный[ ._-]+сезон|весь[ ._-]+сезон")
    private val seriesPack = token("complete[ ._-]+series|all[ ._-]+seasons|все[ ._-]+сезоны|полный[ ._-]+сериал")
    private val specials = token("special[ ._-]+episodes?|specials|спецвыпуск(?:и)?")
    private val yearBoundary = token("(?:19|20)[0-9]{2}(?=[).\\s_]|$)")
    private val technicalBoundary = token("2160p|1080[pi]|720p|480p|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray")
    private val digits = Regex("\\d+")

    fun reportedLanguages(value: String): Set<String> = languages.find(value)

    fun parse(title: String): ReleaseMetadata {
        val year = yearBoundary.findAll(title).lastOrNull {
            it.range.first > 0 && technicalBoundary.find(title, it.range.last + 1) != null
        }
        val technical = year?.let { title.drop(it.range.last + 1) } ?: title
        val noSubtitleMatch = noSubs.containsMatchIn(technical)
        val audioTitle = noSubs.replace(technical, " ")
        val subtitleMatches = subtitles.findAll(audioTitle).toList()
        val withoutSubs = subtitles.replace(audioTitle, " ")
        val studio = voices.find(technical)
        val taggedAudio = audioTag.findAll(withoutSubs).flatMap { languages.find(it.value) }.toSet()
        val audioTail = releaseTail.find(withoutSubs)?.range?.last?.let { withoutSubs.drop(it + 1) }
            ?: withoutSubs.takeIf { year != null }.orEmpty()
        val languageTags = titleLanguages.find(audioTail)
        val studioLanguages = studio.mapTo(mutableSetOf()) { if (it in ukrainianStudios) "uk" else "ru" }
        return ReleaseMetadata(
            resolution = resolutions.find(technical).firstOrNull(), formats = formats.find(technical), videoCodecs = video.find(technical),
            bitDepth = bits.find(technical)?.groupValues?.get(1)?.toIntOrNull(), color = color.find(technical), editions = editions.find(technical),
            audioLanguages = taggedAudio + languageTags + studioLanguages,
            audioCodecs = audio.find(technical), channels = channels.findAll(technical).map { it.value }.toSet(),
            translations = translations.find(technical), studios = studio,
            subtitleLanguages = subtitleMatches.flatMap { languages.find(it.value) }.toSet(),
            hasSubtitles = when { subtitleMatches.isNotEmpty() -> true; noSubtitleMatch -> false; else -> null },
            scope = episodes(technical), dualAudio = dualAudio.containsMatchIn(withoutSubs),
        )
    }

    private fun episodes(title: String): ReleaseEpisodes {
        val compactMatches = compact.findAll(title).toList()
        val crossMatches = cross.findAll(title).toList()
        val seasons = buildSet {
            compactMatches.forEach { add(it.groupValues[1].toInt()) }
            crossMatches.forEach { add(it.groupValues[1].toInt()) }
            (season.findAll(title) + suffixSeason.findAll(title)).forEach {
                val first = it.groupValues[1].toInt()
                addAll(range(first, it.groupValues.getOrNull(2)?.toIntOrNull()))
            }
        }
        val span = if (seasons.isEmpty()) null else (seasons.min()..seasons.max()).takeIf { it.count() == seasons.size }
        val episodes = buildSet {
            compactMatches.forEach {
                val first = it.groupValues[2].toInt()
                val tail = it.groupValues[3]
                val rest = digits.findAll(tail).map { match -> match.value.toInt() }.toList()
                if (tail.trimStart().startsWithAnyDash() && rest.size == 1) addAll(range(first, rest.single()))
                else { add(first); addAll(rest) }
            }
            crossMatches.forEach { add(it.groupValues[2].toInt()) }
            if (compactMatches.isEmpty() && crossMatches.isEmpty()) {
                (episode.findAll(title) + suffixEpisode.findAll(title)).forEach {
                    addAll(range(it.groupValues[1].toInt(), it.groupValues.getOrNull(2)?.toIntOrNull()))
                }
            }
        }
        return ReleaseEpisodes(span, episodes, seasonPack.containsMatchIn(title), seriesPack.containsMatchIn(title),
            0 in seasons || specials.containsMatchIn(title), seasons)
    }

    private fun String.startsWithAnyDash() = firstOrNull() in listOf('-', '–', '—')
    private fun range(first: Int, last: Int?) = if (last != null && last >= first) (first..last).toSet() else setOf(first)
}
