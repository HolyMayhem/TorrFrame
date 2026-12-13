package tv.torrframe.core.telemetry

import android.content.Context
import android.content.res.Configuration
import org.json.JSONArray
import org.json.JSONObject
import tv.torrframe.BuildConfig
import tv.torrframe.R
import java.util.Locale

internal data class PrivacySection(val title: String, val lines: List<String>) {
    fun json() = JSONObject().put("title", title).put("lines", JSONArray(lines))
}

internal fun privacySections(context: Context, language: String, data: TelemetryPayload,
    consent: TelemetryConsent): List<PrivacySection> {
    val locale = Locale.forLanguageTag(if (language == "ru") "ru" else "en")
    val translated = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
    fun text(id: Int, vararg args: Any) = translated.getString(id, *args)
    fun section(id: Int, vararg lines: String) = PrivacySection(text(id), lines.toList())
    val platform = text(when (data.device.deviceType) {
        "Android TV" -> R.string.telemetry_platform_tv
        "Phone" -> R.string.telemetry_platform_phone
        "Tablet" -> R.string.telemetry_platform_tablet
        else -> R.string.telemetry_platform_unknown
    })
    val memory = when (data.device.ramBucket) {
        "lt1" -> text(R.string.telemetry_ram_below)
        "gte8" -> text(R.string.telemetry_ram_above)
        "Unknown" -> text(R.string.telemetry_ram_unknown)
        else -> text(R.string.telemetry_ram_range, data.device.ramBucket.replace("to", "–"))
    }
    val architecture = when (data.device.architecture) {
        "arm64-v8a" -> "ARM64"
        "armeabi-v7a" -> "ARMv7"
        else -> text(R.string.telemetry_ram_unknown)
    }
    val theme = text(when {
        data.theme == "light" -> R.string.ui_theme_light
        data.theme == "amoled" && data.dimensions != null -> R.string.ui_theme_amoled
        else -> R.string.ui_theme_dark
    })
    val interfaceLanguage = text(if (data.language == "ru") R.string.telemetry_language_ru else R.string.telemetry_language_en)
    val accent = data.dimensions?.accent?.let {
        text(when (it) {
            "white" -> R.string.ui_accent_white
            "orange" -> R.string.ui_accent_orange
            "pink" -> R.string.ui_accent_pink
            "blue" -> R.string.ui_accent_blue
            else -> R.string.ui_accent_green
        })
    }
    val sections = mutableListOf(
        section(R.string.telemetry_section_purpose, text(R.string.telemetry_description),
            text(if (consent == TelemetryConsent.Enabled) R.string.telemetry_currently_enabled else R.string.telemetry_currently_disabled)),
        section(R.string.telemetry_section_app, text(R.string.telemetry_version_line, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            *listOfNotNull(data.dimensions?.let { text(R.string.telemetry_matrix_line, EMBEDDED_MATRIX) }).toTypedArray()),
        section(R.string.telemetry_section_device, text(R.string.telemetry_device_line, platform, data.device.api),
            text(R.string.telemetry_hardware_line, architecture, memory)),
    )
    sections += PrivacySection(text(R.string.telemetry_section_appearance), listOfNotNull(
        text(R.string.telemetry_appearance_line, theme, interfaceLanguage),
        accent?.let { text(R.string.telemetry_accent_line, it) },
        data.dimensions?.scale?.let {
            text(when (it) {
                "compact" -> R.string.telemetry_scale_compact
                "large" -> R.string.telemetry_scale_large
                else -> R.string.telemetry_scale_default
            })
        }))
    sections += section(R.string.telemetry_section_features, text(R.string.telemetry_features_line))
    sections += section(R.string.telemetry_section_region, text(R.string.telemetry_region_line))
    sections += section(R.string.telemetry_section_activity, text(R.string.telemetry_activity_line),
        *listOfNotNull(data.usage?.counts?.get(TelemetryCounter.Sessions)?.takeIf { data.dimensions != null }
            ?.let { text(R.string.telemetry_sessions_line, it) }).toTypedArray())
    sections += section(R.string.telemetry_section_diagnostics,
        text(if (data.dimensions != null) R.string.telemetry_diagnostics_line else R.string.telemetry_diagnostics_basic))
    sections += section(R.string.telemetry_section_identity, text(R.string.telemetry_identity_line), text(R.string.telemetry_reset_hint))
    sections += section(R.string.telemetry_section_excluded, text(R.string.telemetry_excluded_line))
    return sections
}
