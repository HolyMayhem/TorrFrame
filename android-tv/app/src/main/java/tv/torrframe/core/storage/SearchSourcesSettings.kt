package tv.torrframe.core.storage

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

enum class ExternalSearchSource(val id: String, val title: String, val selectedServer: Boolean = false) {
    Jackett("jackett", "Jackett"), Prowlarr("prowlarr", "Prowlarr"), JacRed("jacred", "JacRed"),
    TorrServer("torrserver", "TorrServer Search", true), Torznab("torznab", "TorrServer Torznab", true);

    fun hasRequiredKey(key: String) = key.isNotBlank() || (this != Jackett && this != Prowlarr)
}

data class SearchSourceSettings(val enabled: Boolean = false, val url: String = "", val key: String = "",
    val backupUrl: String = "", val backupKey: String = "", val timeoutMs: Long = 18_000) {
    fun publicJson() = JSONObject().put("enabled", enabled).put("url", url).put("backupUrl", backupUrl)
        .put("timeoutMs", timeoutMs).put("keyConfigured", key.isNotBlank()).put("backupKeyConfigured", backupKey.isNotBlank())

    fun configuredFor(source: ExternalSearchSource, selectedServerUrl: String): Boolean =
        endpoint(if (source.selectedServer) selectedServerUrl else url) != null && source.hasRequiredKey(key)

    fun validated(): SearchSourceSettings {
        require(timeoutMs in 5_000..60_000 && key.length <= 4096 && backupKey.length <= 4096)
        for (address in listOf(url, backupUrl)) if (address.isNotBlank()) require(endpoint(address) != null)
        return copy(url = url.trim(), key = key.trim(), backupUrl = backupUrl.trim(), backupKey = backupKey.trim())
    }

    override fun toString() = "SearchSourceSettings(enabled=$enabled, timeoutMs=$timeoutMs)"

    companion object {
        fun endpoint(address: String): HttpUrl? = address.trim().takeIf { it.length <= 4096 }?.toHttpUrlOrNull()
            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null }
    }
}

internal fun Settings.searchSource(source: ExternalSearchSource): SearchSourceSettings {
    val value = externalSearch[source] ?: SearchSourceSettings()
    return if (source == ExternalSearchSource.Jackett) value.copy(
        enabled = jackettEnabled, url = jackettUrl, key = jackettKey)
    else value
}

internal fun Settings.withSearchSource(source: ExternalSearchSource, value: SearchSourceSettings): Settings {
    val updated = value.validated()
    return if (source == ExternalSearchSource.Jackett) copy(jackettEnabled = updated.enabled,
        jackettUrl = updated.url, jackettKey = updated.key,
        externalSearch = externalSearch + (source to updated.copy(enabled = false, url = "", key = "")))
    else copy(externalSearch = externalSearch + (source to updated))
}

internal object SearchSourcesCodec {
    fun settings(sources: Map<ExternalSearchSource, SearchSourceSettings>) = JSONObject().apply {
        sources.forEach { (source, value) -> put(source.id, value.publicJson()) }
    }
    fun credentials(sources: Map<ExternalSearchSource, SearchSourceSettings>) = JSONObject().apply {
        sources.forEach { (source, value) ->
            if (value.key.isNotEmpty() || value.backupKey.isNotEmpty())
                put(source.id, JSONObject().put("key", value.key).put("backupKey", value.backupKey))
        }
    }
    fun decode(encoded: String?, protected: String): Map<ExternalSearchSource, SearchSourceSettings> {
        val fields = runCatching { JSONObject(encoded.orEmpty()) }.getOrNull() ?: return emptyMap()
        val keys = runCatching { JSONObject(protected) }.getOrElse { JSONObject() }
        return ExternalSearchSource.entries.mapNotNull { source ->
            val row = fields.optJSONObject(source.id) ?: return@mapNotNull null
            val secret = keys.optJSONObject(source.id)
            val value = SearchSourceSettings(row.optBoolean("enabled"), row.optString("url"),
                secret?.optString("key").orEmpty(), row.optString("backupUrl"),
                secret?.optString("backupKey").orEmpty(), row.optLong("timeoutMs", 18_000))
            runCatching { source to value.validated() }.getOrNull()
        }.toMap()
    }

    fun edit(base: Settings, edits: JSONObject): Settings =
        edits.keys().asSequence().fold(base) { settings, id ->
            val source = ExternalSearchSource.entries.first { it.id == id }
            val patch = edits.getJSONObject(id)
            require(patch.keys().asSequence().all { it in setOf("enabled", "url", "key", "backupUrl", "backupKey", "timeoutMs") })
            require(!patch.has("enabled") || patch.get("enabled") is Boolean)
            val old = settings.searchSource(source)
            settings.withSearchSource(source, old.copy(enabled = patch.optBoolean("enabled", old.enabled),
                url = patch.optString("url", old.url), key = patch.optString("key", old.key),
                backupUrl = patch.optString("backupUrl", old.backupUrl), backupKey = patch.optString("backupKey", old.backupKey),
                timeoutMs = if (patch.has("timeoutMs")) patch.getLong("timeoutMs") else old.timeoutMs))
        }
}
