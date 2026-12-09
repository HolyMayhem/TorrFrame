package tv.torrframe.features.updates

import tv.torrframe.ui.theme.SurfaceContainer
import tv.torrframe.ui.theme.TorrFrameShapes
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import tv.torrframe.BuildConfig
import tv.torrframe.R
import tv.torrframe.ui.components.*
import tv.torrframe.ui.theme.Surface
import java.text.DateFormat
import java.util.Date

@Composable
fun UpdatesPanel(state: UpdatesUi, vm: UpdatesViewModel, install: () -> Unit) {
    var notes by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val enabled = !state.busy && !state.installing && state.launch == null
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TvText(stringResource(R.string.update_installed_version, BuildConfig.VERSION_NAME))
        TvText(stringResource(R.string.update_embedded_server, "MatriX.146.1"))
        if (state.lastCheck > 0) TvText(stringResource(R.string.update_last_check,
            DateFormat.getDateTimeInstance().format(Date(state.lastCheck))))
        TvToggle(stringResource(R.string.update_auto_check), state.autoCheck) {
            vm.preferences(it, state.autoDownload)
        }
        TvToggle(stringResource(R.string.update_auto_download), state.autoDownload) {
            vm.preferences(state.autoCheck, it)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TvAction(stringResource(R.string.settings_check_server_update), enabled, action = vm::server)
            TvAction(stringResource(R.string.settings_check_app_update), enabled, action = vm::check)
        }
        state.asset?.let { asset ->
            TvText(releaseSummary(asset), translate = false)
            if (asset.notes.isNotBlank()) TvAction(stringResource(R.string.update_changelog)) { notes = true }
            if (notes) UpdateNotes(asset, onClose = { notes = false })
            if (state.downloaded == null) TvAction(stringResource(R.string.settings_download_update, asset.version),
                enabled, action = vm::download)
        }
        if (state.asset != null) {
            TvText(stringResource(R.string.update_install_warning))
            TvAction(stringResource(R.string.update_now), enabled, primary = true, action = install)
        }
        val progress = state.progress
        if (progress != null) {
            fun size(value: Long) = Formatter.formatShortFileSize(context, value)
            val percent = if (progress.total > 0) "${progress.bytes * 100 / progress.total}%" else "—"
            if (progress.total > 0) TvProgress(progress.bytes.toFloat() / progress.total)
            Message(stringResource(R.string.update_download_progress, percent, size(progress.bytes),
                progress.total.takeIf { it > 0 }?.let(::size) ?: "—", size(progress.bytesPerSecond)))
            TvAction(stringResource(R.string.update_cancel_download), style = TorrFrameActionStyle.Outlined, action = vm::cancel)
        } else {
            Message(if (state.busy) stringResource(R.string.settings_checking_update) else state.message)
        }
    }
}

@Composable
private fun releaseSummary(asset: UpdateAsset): String = stringResource(R.string.update_release_summary,
    asset.version, asset.publishedAt.substringBefore('T').ifBlank { "—" },
    if (asset.size > 0) Formatter.formatShortFileSize(LocalContext.current, asset.size) else "—")

@Composable
internal fun UpdateNotes(asset: UpdateAsset, onClose: () -> Unit, onUpdate: (() -> Unit)? = null) {
    val focus = remember { FocusRequester() }
    var expanded by remember(asset) { mutableStateOf(onUpdate == null) }
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.widthIn(max = 540.dp).background(SurfaceContainer, TorrFrameShapes.dialog).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TvText(stringResource(R.string.app_name))
            if (onUpdate != null) TvText(stringResource(R.string.update_installed_version, BuildConfig.VERSION_NAME))
            if (asset.title != asset.version) TvText(asset.title, maxLines = 2, translate = false)
            TvText(releaseSummary(asset), translate = false)
            if (asset.notes.isNotBlank()) {
                TvText(if (expanded) asset.notes else asset.notes.take(300), translate = false,
                    modifier = if (expanded) Modifier.heightIn(max = 176.dp).verticalScroll(rememberScrollState()).focusable()
                    else Modifier, maxLines = if (expanded) Int.MAX_VALUE else 4)
                if (!expanded) TvAction(stringResource(R.string.update_changelog)) { expanded = true }
            }
            if (onUpdate != null) TvText(stringResource(R.string.update_install_warning))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvAction(stringResource(if (onUpdate == null) R.string.update_close_notes else R.string.update_later),
                    modifier = Modifier.focusRequester(focus), style = TorrFrameActionStyle.Text, action = onClose)
                if (onUpdate != null) TvAction(stringResource(R.string.update_now), action = onUpdate)
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
