package tv.torrframe.core.telemetry

import android.app.ActivityManager
import android.content.Context
import tv.torrframe.core.device.DeviceHardware
import tv.torrframe.core.device.DeviceType
import android.os.Build
import android.os.Process
import org.json.JSONObject
import tv.torrframe.BuildConfig
import java.time.LocalDate
import java.util.Locale

enum class TelemetryFeature(val field: String) {
    BuiltinTorrServer("builtinTorrServer"), ExternalTorrServer("externalTorrServer"),
    BuiltinPlayer("builtinPlayer"), ExternalPlayer("externalPlayer"), PhoneRemote("phoneRemote"),
    TorrentSearch("torrentSearch"), Jackett("jackett"), Tmdb("tmdb"), Cub("cub"), Afr("afr"),
    Favorites("favorites"), WatchLater("watchLater"),
    UnifiedSearch("unifiedSearch"), Prowlarr("prowlarr"), JacRed("jacred"),
    TorrServerSearch("torrServerSearch"), Torznab("torznab"), ExoPlayer("exoPlayer"), LibVlc("libVlc"),
    AppUpdates("appUpdates");
    val bit get() = 1 shl ordinal
    companion object {
        val legacy = entries.take(12)
    }
}

internal enum class TelemetryCounter(val field: String) {
    Sessions("sessions"), Searches("searches"), SearchResults("searchResults"),
    PlaybackStarts("playbackStarts"), PlaybackErrors("playbackErrors"),
    UpdatesSucceeded("updatesSucceeded"), UpdatesFailed("updatesFailed")
}

internal const val DAILY_COUNTER_LIMIT = 255
internal const val EMBEDDED_MATRIX = BuildConfig.MATRIX_VERSION

data class TelemetryAppearance(val language: String, val theme: String, val accent: String, val scale: Int) {
    internal fun dimensions(device: DeviceSnapshot) = TelemetryDimensions(
        when (device.deviceType) {
            "Android TV" -> "tv"
            "Phone" -> "phone"
            "Tablet" -> "tablet"
            else -> "unknown"
        },
        accent.takeIf { it in setOf("white", "orange", "pink", "blue", "green") } ?: "green",
        when { scale < 100 -> "compact"; scale > 100 -> "large"; else -> "default" }
    )
}

internal data class TelemetryDimensions(val form: String, val accent: String, val scale: String) {
    fun json() = JSONObject().put("form", form).put("accent", accent).put("scale", scale).put("matrix", EMBEDDED_MATRIX)
}

internal data class DeviceSnapshot(
    val api: Int, val manufacturer: String, val model: String, val architecture: String,
    val ramBucket: String, val deviceType: String
) {
    companion object {
        fun read(context: Context): DeviceSnapshot {
            val ram = runCatching {
                ActivityManager.MemoryInfo().apply { context.getSystemService(ActivityManager::class.java).getMemoryInfo(this) }.totalMem
            }.getOrDefault(0)
            val type = runCatching {
                when (DeviceHardware.read(context).type) {
                    DeviceType.TV -> "Android TV"
                    DeviceType.Phone -> "Phone"
                    DeviceType.Tablet -> "Tablet"
                    DeviceType.Unknown -> "Unknown"
                }
            }.getOrDefault("Unknown")
            val is64 = Process.is64Bit()
            val supported = if (is64) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
            val abi = (if (is64) "arm64-v8a" else "armeabi-v7a").takeIf { it in supported } ?: "Unknown"
            return DeviceSnapshot(Build.VERSION.SDK_INT, manufacturer(Build.MANUFACTURER), model(Build.MODEL), abi, memory(ram), type)
        }

        fun manufacturer(raw: String?): String = tag(raw, mapOf(
            "xiaomi" to "Xiaomi", "google" to "Google", "nvidia" to "NVIDIA", "sony" to "Sony", "tcl" to "TCL",
            "hisense" to "Hisense", "philips" to "Philips", "amazon" to "Amazon", "onn" to "onn.",
            "onn." to "onn.", "mecool" to "Mecool", "homatics" to "Homatics"))
        fun model(raw: String?): String = tag(raw, mapOf(
            "mibox4" to "Mi Box S", "mi box s" to "Mi Box S", "mibox4s" to "Mi Box S", "mi tv stick" to "Mi TV Stick",
            "xiaomi tv box s" to "Xiaomi TV Box S", "chromecast" to "Chromecast with Google TV",
            "google tv streamer" to "Google TV Streamer", "shield android tv" to "SHIELD TV", "shield tv" to "SHIELD TV",
            "shield tv pro" to "SHIELD TV Pro", "sdk_google_atv64_arm64" to "Android TV Emulator"))
        private fun tag(value: String?, allowlist: Map<String, String>): String =
            when (val key = value?.trim()?.lowercase(Locale.ROOT)) {
                null, "", "unknown" -> "Unknown"
                else -> allowlist[key] ?: "Other"
            }
        fun memory(bytes: Long): String {
            val gib = 1L shl 30
            return when {
                bytes <= 0 -> "Unknown"
                bytes < gib -> "lt1"
                bytes < 2 * gib -> "1to2"
                bytes < 3 * gib -> "2to3"
                bytes < 4 * gib -> "3to4"
                bytes < 6 * gib -> "4to6"
                bytes < 8 * gib -> "6to8"
                else -> "gte8"
            }
        }
    }
}

internal data class UsageReport(val date: LocalDate, val features: Int, val counts: Map<TelemetryCounter, Int> = emptyMap()) {
    fun json(extended: Boolean): JSONObject = JSONObject().put("date", date.toString()).put("features", JSONObject().apply {
        (if (extended) TelemetryFeature.entries else TelemetryFeature.legacy).forEach { put(it.field, features and it.bit != 0) }
    }).apply {
        if (extended) put("counts", JSONObject().apply {
            TelemetryCounter.entries.forEach { put(it.field, counts[it] ?: 0) }
        })
    }
}

internal data class TelemetryPayload(
    val installationID: String?, val device: DeviceSnapshot, val language: String, val theme: String,
    val usage: UsageReport?, val dimensions: TelemetryDimensions? = null,
) {
    fun json(): JSONObject = JSONObject().put("schemaVersion", if (dimensions == null) 1 else 2)
        .put("installationID", installationID ?: JSONObject.NULL)
        .put("appVersion", BuildConfig.VERSION_NAME).put("appVersionCode", BuildConfig.VERSION_CODE)
        .put("androidApiLevel", device.api).put("manufacturer", device.manufacturer).put("deviceModel", device.model)
        .put("cpuArchitecture", device.architecture).put("ramBucket", device.ramBucket)
        .put("deviceType", if (device.deviceType in setOf("Phone", "Tablet")) "Other" else device.deviceType)
        .put("interfaceLanguage", if (language == "ru") "ru" else "en")
        .put("theme", when {
            theme == "light" -> "light"
            theme == "amoled" && dimensions != null -> "amoled"
            else -> "dark"
        })
        .apply {
            dimensions?.let { put("dimensions", it.json()) }
            usage?.let { put("usage", it.json(dimensions != null)) }
        }
}
