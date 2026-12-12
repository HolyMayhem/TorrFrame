package tv.torrframe.phoneRemote.api

import org.json.JSONObject
import tv.torrframe.core.network.PosterLanguage
import tv.torrframe.core.storage.*
import tv.torrframe.features.player.*

/** Only explicitly editable preferences cross the API. Server changes use TorrServerActions. */
import tv.torrframe.core.performance.*

internal object RemoteSettings {
    private val fields = setOf("jackettEnabled", "jackettUrl", "jackettKey", "metadataOrder", "aniListEnabled", "language", "resume",
        "audioLanguage", "subtitleLanguage", "uiLanguage", "uiTheme", "uiAccent",
        "uiScalePercent", "uiSoundsEnabled", "animationsEnabled", "showNavigationHints", "playerMode", "externalPlayer", "groupSeriesBySeason", "builtInPlayer", "torrentSearch", "catalogNetwork", "performance", "externalSearch")
    fun edit(current: Settings, edits: JSONObject): Settings {
        require(edits.keys().asSequence().all { it in fields })
        fun text(key: String, old: String, limit: Int) = if (edits.has(key)) edits.getString(key).also { require(it.length <= limit) } else old
        fun flag(key: String, old: Boolean): Boolean {
            if (!edits.has(key)) return old
            require(edits.get(key) is Boolean)
            return edits.getBoolean(key)
        }
        val player = merge(JSONObject(current.builtInPlayer.encode()), if (edits.has("builtInPlayer")) edits.getJSONObject("builtInPlayer") else null)
        require(player.get("autoNextEpisode") is Boolean)
        require(player.getDouble("speed").toFloat() in PlayerPreferences.SPEEDS)
        require(player.getInt("subtitleSize") in PlayerPreferences.SUBTITLE_SIZES)
        require(player.getInt("subtitleMargin") in PlayerPreferences.SUBTITLE_MARGINS)
        require(player.getString("aspect") in VideoAspect.entries.map { it.name })
        require(player.getString("decoder") in AudioDecoder.entries.map { it.name })
        require(player.getString("subtitleColor") in SubtitleColor.entries.map { it.name })
        val search = merge(JSONObject(TorrentSearchSettingsCodec.encode(current.torrentSearch)), if (edits.has("torrentSearch")) edits.getJSONObject("torrentSearch") else null, setOf("sources"))
        require(search.get("preferRussian") is Boolean)
        val options = TorrentSearchSettingsCodec.decode(search.toString())
        require(search.getLong("minBytes") == options.minBytes && search.getLong("maxBytes") == options.maxBytes &&
            search.getLong("minSeeds") == options.minSeeds && search.getLong("timeout") == options.sourceTimeoutMs &&
            search.getString("titleMode") == options.titleMode.name)
        for ((key, allowed) in listOf("resolutions" to tv.torrserve.torrentsearch.model.TorrentSearchOptions.RESOLUTIONS,
            "formats" to tv.torrserve.torrentsearch.model.TorrentSearchOptions.FORMATS,
            "preferredTitleLanguages" to tv.torrserve.torrentsearch.model.TorrentSearchOptions.TITLE_LANGUAGES)) {
            val values = search.getJSONArray(key)
            require((0 until values.length()).all { values.getString(it) in allowed })
        }
        val language = text("language", current.language, 5); require(language in listOf("en-US", "ru-RU"))
        val uiLanguage = text("uiLanguage", current.uiLanguage, 2); require(uiLanguage in listOf("en", "ru"))
        val theme = text("uiTheme", current.uiTheme, 6)
        require(UiTheme.entries.any { it.id == theme })
        val accent = text("uiAccent", current.uiAccent, 10); require(accent in UiAccent.colors)
        val scale = edits.optInt("uiScalePercent", current.uiScalePercent); require(scale == UiScale.normalized(scale))
        val mode = text("playerMode", current.playerMode.name, 10); require(mode in PlayerMode.entries.map { it.name })
        val order = edits.optJSONArray("metadataOrder")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: current.metadataOrder
        val network = catalogNetwork(current.catalogNetwork, if (edits.has("catalogNetwork")) edits.getJSONObject("catalogNetwork") else null)
        val performance = merge(JSONObject(current.performance.encode()).put("torrentCacheMb", current.cacheMb),
            if (edits.has("performance")) edits.getJSONObject("performance") else null)
        val cacheMb = performance.getInt("torrentCacheMb")
        val imageMb = performance.getInt("imageCacheMb")
        require(cacheMb in 16..4096 && imageMb in 8..96 && performance.get("preload") is Boolean)
        val animations = flag("animationsEnabled", current.animationsEnabled)
        val motion = MotionLevel.valueOf(performance.getString("motion"))
        val preferences = PerformancePreferences(PerformanceProfile.valueOf(performance.getString("profile")),
            imageMb, if (edits.has("animationsEnabled") && animations && motion == MotionLevel.Off) MotionLevel.Full else motion,
            MotionLevel.valueOf(performance.getString("effects")), performance.getBoolean("preload"),
            BackgroundLevel.valueOf(performance.getString("background")))
        val updated = current.copy(jackettEnabled = flag("jackettEnabled", current.jackettEnabled), jackettUrl = text("jackettUrl", current.jackettUrl, 4096), jackettKey = text("jackettKey", current.jackettKey, 4096),
            metadataOrder = MetadataPriority.normalized(order), aniListEnabled = flag("aniListEnabled", current.aniListEnabled), language = language,
            resume = flag("resume", current.resume), audioLanguage = text("audioLanguage", current.audioLanguage, 40).trim(),
            subtitleLanguage = text("subtitleLanguage", current.subtitleLanguage, 40).trim(),
            uiLanguage = uiLanguage, uiTheme = theme, uiAccent = accent, uiScalePercent = scale,
            uiSoundsEnabled = flag("uiSoundsEnabled", current.uiSoundsEnabled),
            animationsEnabled = animations, showNavigationHints = flag("showNavigationHints", current.showNavigationHints),
            playerMode = PlayerMode.valueOf(mode), externalPlayer = text("externalPlayer", current.externalPlayer, 500),
            groupSeriesBySeason = flag("groupSeriesBySeason", current.groupSeriesBySeason),
            builtInPlayer = PlayerPreferences.decode(player.toString()), torrentSearch = options, catalogNetwork = network, performance = preferences, cacheMb = cacheMb)
        return edits.optJSONObject("externalSearch")?.let { SearchSourcesCodec.edit(updated, it) } ?: updated
    }
    private fun catalogNetwork(current: tv.torrframe.core.network.CatalogNetworkSettings, edits: JSONObject?): tv.torrframe.core.network.CatalogNetworkSettings {
        if (edits == null) return current
        require(edits.keys().asSequence().all { it in setOf("route", "source", "apiProxy", "imageMirrors", "cubUrl", "cubToken", "showFavorites", "showWatchLater", "posterLanguage") })
        fun text(key: String, old: String) = if (edits.has(key)) edits.getString(key) else old
        fun flag(key: String, old: Boolean): Boolean {
            if (!edits.has(key)) return old
            require(edits.get(key) is Boolean)
            return edits.getBoolean(key)
        }
        val mirrors = if (edits.has("imageMirrors")) edits.getJSONArray("imageMirrors").let { a ->
            require(a.length() <= 3); (0 until a.length()).map { a.getString(it) }
        } else current.imageMirrors
        return current.copy(route = tv.torrframe.core.network.CatalogRoute.valueOf(text("route", current.route.name)),
            source = tv.torrframe.core.network.CatalogSource.valueOf(text("source", current.source.name)),
            apiProxy = text("apiProxy", current.apiProxy), imageMirrors = mirrors,
            cubUrl = text("cubUrl", current.cubUrl), cubToken = text("cubToken", current.cubToken),
            showFavorites = flag("showFavorites", current.showFavorites), showWatchLater = flag("showWatchLater", current.showWatchLater),
            posterLanguage = PosterLanguage.valueOf(text("posterLanguage", current.posterLanguage.name))).validated()
    }
    private fun merge(base: JSONObject, edits: JSONObject?, optional: Set<String> = emptySet()): JSONObject {
        edits?.keys()?.asSequence()?.forEach { key ->
            require(base.has(key) || key in optional)
            if (edits.isNull(key) && key in optional) base.remove(key) else base.put(key, edits.get(key))
        }
        return base
    }
}
