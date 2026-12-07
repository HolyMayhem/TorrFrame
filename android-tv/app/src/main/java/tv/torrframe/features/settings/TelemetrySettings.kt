package tv.torrframe.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import tv.torrframe.R
import tv.torrframe.core.telemetry.PrivacySection
import tv.torrframe.ui.components.LocalUiLanguage
import tv.torrframe.core.telemetry.TelemetryConsent
import tv.torrframe.core.telemetry.TelemetryController
import tv.torrframe.ui.components.Confirm
import tv.torrframe.ui.components.TvBackAction
import tv.torrframe.ui.components.TvAction
import tv.torrframe.ui.components.TvText
import tv.torrframe.ui.components.TvToggle
import tv.torrframe.ui.sound.UiDialog
import tv.torrframe.ui.theme.FocusBorderColor
import tv.torrframe.ui.theme.Muted

@Composable internal fun TelemetrySettings(controller: TelemetryController) {
    val consent by controller.consent.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val language = LocalUiLanguage.current
    var report by remember { mutableStateOf<List<PrivacySection>?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    fun change(operation: suspend () -> Boolean) {
        if (working) return
        working = true
        controller.changeInAppScope(operation) { saved ->
            failed = !saved
            working = false
        }
    }
    SettingsGroup(stringResource(R.string.telemetry_privacy)) {
        TvText(stringResource(R.string.telemetry_description), color = Muted)
        TvAction(stringResource(R.string.telemetry_preview), enabled = !working, modifier = Modifier.testTag("telemetry:preview")) {
            scope.launch { report = controller.privacy(context, language) }
        }
        TvAction(stringResource(R.string.telemetry_reset), enabled = !working && consent == TelemetryConsent.Enabled,
            modifier = Modifier.testTag("telemetry:reset")) { confirmReset = true }
        if (consent != TelemetryConsent.Loading) {
            TvToggle(stringResource(R.string.telemetry_enable), consent == TelemetryConsent.Enabled,
                Modifier.testTag("telemetry:toggle")) { enabled -> change { controller.choose(enabled) } }
        }
        if (failed) TvText(stringResource(R.string.settings_operation_failed), color = Muted)
    }
    report?.let { data ->
        val dismiss = { report = null }
        val first = remember { FocusRequester() }
        UiDialog(onDismissRequest = dismiss) {
            var technical by remember { mutableStateOf<String?>(null) }
            SettingsGroup(stringResource(R.string.telemetry_privacy_screen)) {
                LazyColumn(Modifier.heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .57f).fillMaxWidth()
                    .testTag("telemetry:summary"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(data, key = { _, section -> section.title }) { index, section ->
                        var focused by remember { mutableStateOf(false) }
                        val focus = if (index == 0) Modifier.focusRequester(first).testTag("telemetry:first-section") else Modifier
                        Column(Modifier.fillMaxWidth().then(focus).onFocusChanged { focused = it.isFocused }
                            .focusable().border(1.dp, if (focused) FocusBorderColor else Color.Transparent, RoundedCornerShape(8.dp))
                            .padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TvText(section.title, style = MaterialTheme.typography.titleMedium, translate = false)
                            section.lines.forEach { line -> TvText(line, color = Muted, translate = false) }
                        }
                    }
                    item("technical") {
                        TvAction(stringResource(R.string.telemetry_technical)) {
                            if (technical == null) scope.launch { technical = controller.preview() }
                            else technical = null
                        }
                    }
                    technical?.let {
                        item("json") { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)) }
                    }
                }
                TvBackAction(Modifier.testTag("telemetry:close-preview"), dismiss)
            }
            LaunchedEffect(Unit) { withFrameNanos {}; first.requestFocus() }
        }
    }
    if (confirmReset) Confirm(stringResource(R.string.telemetry_reset), stringResource(R.string.telemetry_reset_hint),
        dismiss = { confirmReset = false }, confirmLabel = stringResource(R.string.telemetry_reset_confirm), destructive = true) {
        confirmReset = false
        change { controller.reset() }
    }
}
