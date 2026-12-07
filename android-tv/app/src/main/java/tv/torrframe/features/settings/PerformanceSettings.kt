package tv.torrframe.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.torrframe.R
import tv.torrframe.core.performance.*
import tv.torrframe.core.storage.Settings
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.Muted

internal fun LazyListScope.performanceItems(settings: Settings, policy: PerformancePolicy, edit: ((Settings) -> Settings) -> Unit) {
    val preferences = settings.performance
    fun update(transform: (PerformancePreferences) -> PerformancePreferences) =
        edit { it.copy(performance = transform(it.performance)) }
    item("performance:profile") {
        SettingsGroup(stringResource(R.string.settings_performance)) {
            Choices(PerformanceProfile.entries, preferences.profile, "profile", { stringResource(it.title) }) { choice ->
                edit { it.copy(performance = it.performance.copy(profile = choice),
                    animationsEnabled = if (choice == PerformanceProfile.Maximum) true else it.animationsEnabled) }
            }
            TvText(stringResource(R.string.performance_active_limits, policy.torrentCacheMb, policy.imageCacheMb), color = Muted)
            TvText(stringResource(R.string.performance_next_start), color = Muted)
        }
    }
    if (preferences.profile != PerformanceProfile.Custom) return
    item("performance:server-cache") {
        SettingsGroup(stringResource(R.string.performance_server_cache)) {
            val values = (listOf(16, 32, 48, 64, 96, 128, 256, 512) + settings.cacheMb).distinct().sorted()
            Choices(values, settings.cacheMb, "server-cache", { stringResource(R.string.performance_mb, it) }) { mb ->
                edit { it.copy(cacheMb = mb) }
            }
        }
    }
    item("performance:image-cache") {
        SettingsGroup(stringResource(R.string.performance_image_cache)) {
            val values = (listOf(8, 12, 16, 24, 32, 48, 64, 96) + preferences.imageCacheMb).distinct().sorted()
            Choices(values, preferences.imageCacheMb, "image-cache", { stringResource(R.string.performance_mb, it) }) { mb ->
                update { it.copy(imageCacheMb = mb) }
            }
        }
    }
    item("performance:motion") {
        SettingsGroup(stringResource(R.string.performance_motion)) {
            Choices(MotionLevel.entries, if (settings.animationsEnabled) preferences.motion else MotionLevel.Off,
                "motion", { stringResource(it.title) }) { level ->
                edit { it.copy(animationsEnabled = level != MotionLevel.Off, performance = it.performance.copy(motion = level)) }
            }
        }
    }
    item("performance:effects") {
        SettingsGroup(stringResource(R.string.performance_effects)) {
            Choices(MotionLevel.entries, preferences.effects, "effects", { stringResource(it.title) }) { level -> update { it.copy(effects = level) } }
        }
    }
    item("performance:preload") {
        TvToggle(stringResource(R.string.performance_preload), preferences.preload, Modifier.testTag("performance:preload")) { enabled ->
            update { it.copy(preload = enabled) }
        }
    }
    item("performance:background") {
        SettingsGroup(stringResource(R.string.performance_background)) {
            Choices(BackgroundLevel.entries, preferences.background, "background", { stringResource(it.title) }) { level -> update { it.copy(background = level) } }
        }
    }
}

@Composable
private fun <T> Choices(values: List<T>, selected: T, tag: String, label: @Composable (T) -> String, choose: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value ->
            TvAction(label(value), selected = selected == value, modifier = Modifier.testTag("performance:$tag:$value")) { choose(value) }
        }
    }
}

private val PerformanceProfile.title get() = when (this) {
    PerformanceProfile.Automatic -> R.string.performance_automatic
    PerformanceProfile.Economy -> R.string.performance_economy
    PerformanceProfile.Balanced -> R.string.performance_balanced
    PerformanceProfile.Maximum -> R.string.performance_maximum
    PerformanceProfile.Custom -> R.string.performance_custom
}
private val MotionLevel.title get() = when (this) {
    MotionLevel.Off -> R.string.performance_off
    MotionLevel.Reduced -> R.string.performance_reduced
    MotionLevel.Full -> R.string.performance_full
}
private val BackgroundLevel.title get() = when (this) {
    BackgroundLevel.Low -> R.string.performance_low
    BackgroundLevel.Normal -> R.string.performance_normal
    BackgroundLevel.High -> R.string.performance_high
}
