package tv.torrframe.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.torrframe.R
import tv.torrframe.core.performance.MotionLevel
import tv.torrframe.core.performance.PerformanceProfile
import tv.torrframe.core.performance.PerformancePolicy
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.UiAccent
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.Muted

internal fun LazyListScope.interfaceItems(settings: Settings, policy: PerformancePolicy, vm: SettingsViewModel) {
    item("interface:appearance") {
        SettingsGroup(stringResource(R.string.settings_appearance)) {
            TvText(stringResource(R.string.ui_theme_title), color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvAction(stringResource(R.string.ui_theme_dark), selected = settings.uiTheme == "dark",
                    modifier = Modifier.testTag("appearance:dark")) { vm.theme("dark") }
                TvAction(stringResource(R.string.ui_theme_light), selected = settings.uiTheme == "light",
                    modifier = Modifier.testTag("appearance:light")) { vm.theme("light") }
            }
            TvText(stringResource(R.string.ui_accent_title), color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UiAccent.colors.keys.forEach { color ->
                    val label = when (color) {
                        "white" -> R.string.ui_accent_white
                        "orange" -> R.string.ui_accent_orange
                        "pink" -> R.string.ui_accent_pink
                        "blue" -> R.string.ui_accent_blue
                        else -> R.string.ui_accent_green
                    }
                    TvAction(stringResource(label), selected = settings.uiAccent == color,
                        modifier = Modifier.testTag("appearance:accent:$color")) { vm.accent(color) }
                }
            }
            UiScaleControls(settings.uiScalePercent, vm::scale, vm::resetScale)
        }
    }
    item("interface:language-and-controls") {
        SettingsGroup(stringResource(R.string.settings_language_controls_group)) {
            TvText(stringResource(R.string.ui_language_title), color = Muted)
            ChoiceRow(listOf("en", "ru"), settings.uiLanguage, vm::language)
            TvToggle(stringResource(R.string.ui_navigation_hints), settings.showNavigationHints,
                Modifier.testTag("appearance:hints"), vm::hints)
            TvToggle(stringResource(R.string.ui_sounds), settings.uiSoundsEnabled,
                Modifier.testTag("appearance:sounds"), vm::sounds)
        }
    }
    item("interface:motion") {
        SettingsGroup(stringResource(R.string.settings_motion_group)) {
            val preferences = settings.performance
            val custom = preferences.profile == PerformanceProfile.Custom
            val animationsOn = settings.animationsEnabled && (!custom || preferences.motion != MotionLevel.Off)
            TvToggle(stringResource(R.string.ui_animations), animationsOn,
                Modifier.testTag("appearance:animations"), vm::animations)
            TvText(stringResource(R.string.settings_effective_motion, stringResource(policy.motion.title),
                stringResource(policy.effects.title)), color = Muted)
            if (custom) {
                if (animationsOn) {
                    TvText(stringResource(R.string.performance_motion), color = Muted)
                    Choices(listOf(MotionLevel.Reduced, MotionLevel.Full), preferences.motion, "motion", { stringResource(it.title) }) { level ->
                        vm.edit { it.copy(performance = it.performance.copy(motion = level)) }
                    }
                }
                TvText(stringResource(R.string.performance_effects), color = Muted)
                Choices(MotionLevel.entries, preferences.effects, "effects", { stringResource(it.title) }) { level ->
                    vm.edit { it.copy(performance = it.performance.copy(effects = level)) }
                }
            } else {
                TvText(stringResource(R.string.settings_motion_profile_hint), color = Muted)
            }
        }
    }
}
