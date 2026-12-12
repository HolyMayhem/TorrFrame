package tv.torrframe.features.updates

import tv.torrframe.ui.components.scrollEdgeFade
import android.text.format.Formatter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toPath
import androidx.compose.material3.toShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.graphics.shapes.Morph
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.MaterialTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import tv.torrframe.BuildConfig
import tv.torrframe.R
import tv.torrframe.core.performance.MotionLevel
import tv.torrframe.ui.components.*
import tv.torrframe.ui.sound.UiDialog
import tv.torrframe.ui.theme.*

@Composable
fun UpdatesPanel(state: UpdatesUi, vm: UpdatesViewModel, install: () -> Unit) {
    var showNotes by remember { mutableStateOf(false) }
    var manualCheckRequested by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val language = LocalUiLanguage.current
    val currentLocale = remember(language) { Locale.forLanguageTag(language) }
    val lastCheck = remember(state.lastCheck, currentLocale) {
        state.lastCheck.takeIf { it > 0 }?.let {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, currentLocale).format(Date(it))
        }
    } ?: stringResource(R.string.update_never_checked)
    val enabled = !state.busy && !state.installing && state.launch == null

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().background(SurfaceContainer, TorrFrameShapes.panel).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CurrentVersionMark()
                UpdateValue(stringResource(R.string.update_app_version_label), BuildConfig.VERSION_NAME, prominent = true)
            }
            Column(
                Modifier.fillMaxWidth().background(Surface, TorrFrameShapes.card).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                UpdateValue(stringResource(R.string.update_matrix_version_label), BuildConfig.MATRIX_VERSION)
                UpdateValue(stringResource(R.string.update_last_check_label), lastCheck)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvToggle(stringResource(R.string.update_auto_check), state.autoCheck,
                    Modifier.testTag("updates:auto-check"), vm::setAutoCheck)
                TvAction(stringResource(R.string.settings_check_app_update), enabled = enabled,
                    modifier = Modifier.testTag("updates:check"), icon = R.drawable.ic_refresh) {
                    manualCheckRequested = true
                    vm.check()
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Icon(painterResource(R.drawable.ic_file_info), contentDescription = null, tint = Muted, modifier = Modifier.size(16.dp))
                TvText(stringResource(R.string.update_matrix_hint), color = Muted,
                    style = MaterialTheme.typography.bodySmall, translate = false)
            }
        }

        state.asset?.let { asset ->
            Column(
                Modifier.fillMaxWidth().background(PrimaryContainer, TorrFrameShapes.panel).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvText(stringResource(R.string.update_version_available, asset.version.removePrefix("v")),
                    style = MaterialTheme.typography.titleMedium, color = TextPrimary, translate = false)
                UpdateReleaseMetadata(asset.publishedAt, asset.size)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvAction(stringResource(R.string.update_changelog)) { showNotes = true }
                    TvAction(stringResource(if (state.downloaded != null) R.string.update_install
                        else R.string.update_download_install), enabled, primary = true, action = install)
                }
            }
            if (showNotes) AvailableUpdateDialog(asset, onClose = { showNotes = false }, onInstall = {
                showNotes = false
                install()
            }, canInstall = enabled, downloaded = state.downloaded != null)
        }

        val progress = state.progress
        if (progress != null) {
            fun size(value: Long) = Formatter.formatShortFileSize(context, value)
            val fraction = if (progress.total > 0) (progress.bytes.toFloat() / progress.total).coerceIn(0f, 1f) else null
            fraction?.let { TvProgress(it) }
            Message(stringResource(R.string.update_download_progress, fraction?.let { "${(it * 100).toInt()}%" } ?: "—",
                size(progress.bytes), progress.total.takeIf { it > 0 }?.let(::size) ?: "—", size(progress.bytesPerSecond)))
            TvAction(stringResource(R.string.update_cancel_download), style = TorrFrameActionStyle.Outlined, action = vm::cancel)
        } else if (state.busy || state.failed || state.installing || state.launch != null ||
            (manualCheckRequested && state.asset == null)) {
            Message(if (state.busy) stringResource(R.string.settings_checking_update) else state.message)
        }
    }
}

@Composable
private fun UpdateValue(label: String, value: String, prominent: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TvText(label, color = Muted, style = MaterialTheme.typography.labelMedium, translate = false)
        TvText(value, color = TextPrimary, translate = false,
            style = if (prominent) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentVersionMark() {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val motion = LocalPerformance.current.motion
    val phase = if (LocalAnimationsEnabled.current && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
        rememberInfiniteTransition(label = "version mark").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(if (motion == MotionLevel.Full) 8_000 else 12_000, easing = LinearEasing)),
            label = "rotation and morph",
        )
    } else null
    val morph = remember { Morph(MaterialShapes.SoftBurst, MaterialShapes.Cookie9Sided) }
    val outline = remember { Path() }
    val color = Accent
    Canvas(Modifier.size(40.dp).testTag("updates:version-mark")) {
        val turn = phase?.value ?: 0f
        val progress = ((1 - cos(turn * 2 * PI)) / 2).toFloat()
        val path = morph.toPath(progress, path = outline)
        val diameter = size.minDimension * .76f
        rotate(turn * 360f) {
            inset(horizontal = (size.width - diameter) / 2, vertical = (size.height - diameter) / 2) {
                scale(diameter, diameter, pivot = Offset.Zero) { drawPath(path, color) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdateMark(installed: Boolean, size: Dp) {
    val shape = if (installed) MaterialShapes.Cookie9Sided.toShape() else MaterialShapes.SoftBurst.toShape()
    Box(Modifier.size(size).background(Accent, shape), contentAlignment = Alignment.Center) {
        Icon(painterResource(if (installed) R.drawable.ic_update_done else R.drawable.ic_app_update),
            contentDescription = null, tint = OnAccent, modifier = Modifier.size(size * .46f))
    }
}

@Composable
internal fun AvailableUpdateDialog(asset: UpdateAsset, onClose: () -> Unit, onInstall: () -> Unit,
    canInstall: Boolean = true, downloaded: Boolean = false) {
    val version = asset.version.removePrefix("v")
    ReleaseNotesDialog(
        version = version,
        heading = stringResource(R.string.update_version_available, version),
        notes = ReleaseNotes(asset.title, asset.notes, asset.publishedAt),
        size = asset.size,
        onClose = onClose,
        onInstall = onInstall,
        canInstall = canInstall,
        downloaded = downloaded,
    )
}

@Composable
internal fun InstalledUpdateDialog(notes: ReleaseNotes, onClose: () -> Unit) {
    val version = BuildConfig.VERSION_NAME
    ReleaseNotesDialog(
        version = version,
        heading = stringResource(R.string.update_whats_new_version, version),
        notes = if (notes.body.isBlank() && hasBundledReleaseNotes(version)) {
            notes.copy(body = stringResource(R.string.update_2_0_notes))
        } else notes,
        onClose = onClose,
    )
}

@Composable
private fun ReleaseNotesDialog(version: String, heading: String, notes: ReleaseNotes, onClose: () -> Unit,
    size: Long = 0, onInstall: (() -> Unit)? = null, canInstall: Boolean = true, downloaded: Boolean = false) {
    val closeFocus = remember { FocusRequester() }
    var notesFocused by remember { mutableStateOf(false) }
    val installed = onInstall == null
    UiDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            val dense = maxHeight < 460.dp
            val noteHeight = (maxHeight - if (dense) 176.dp else 228.dp).coerceIn(70.dp, 300.dp)
            Column(
                Modifier.widthIn(max = 540.dp).fillMaxWidth().testTag(if (installed) "updates:installed" else "updates:offer")
                    .background(SurfaceContainer, TorrFrameShapes.dialog).padding(if (dense) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (dense) 8.dp else 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    UpdateMark(installed, if (dense) 40.dp else 52.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TvText(heading, color = TextPrimary, style = MaterialTheme.typography.headlineSmall, translate = false)
                        UpdateReleaseMetadata(notes.publishedAt, size)
                    }
                }
                val scroll = rememberScrollState()
                Column(
                    Modifier.fillMaxWidth().heightIn(max = noteHeight).background(Surface, TorrFrameShapes.card)
                        .then(if (notesFocused) Modifier.border(2.dp, FocusBorderColor, TorrFrameShapes.card) else Modifier)
                        .onFocusChanged { notesFocused = it.isFocused }
                        .scrollEdgeFade(scroll, vertical = true, background = Surface).verticalScroll(scroll).focusable().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (notes.title.isNotBlank() && AppReleases.compare(notes.title.removePrefix("TorrFrame "), version) != 0) {
                        TvText(notes.title, color = TextPrimary, style = MaterialTheme.typography.titleMedium, translate = false,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val lines = remember(notes.body) { formatReleaseNotes(notes.body) }
                    if (lines.isEmpty()) TvText(stringResource(R.string.update_no_notes), color = Muted,
                        style = MaterialTheme.typography.bodyMedium, translate = false)
                    lines.forEach { line ->
                        TvText(line.text, color = TextPrimary, translate = false,
                            style = if (line.heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                            modifier = if (line.heading) Modifier.padding(top = 4.dp) else Modifier)
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TvAction(stringResource(if (installed) R.string.update_close_notes else R.string.update_later),
                        modifier = Modifier.focusRequester(closeFocus).testTag("updates:close"),
                        style = if (installed) TorrFrameActionStyle.Tonal else TorrFrameActionStyle.Text, action = onClose)
                    if (onInstall != null) TvAction(stringResource(if (downloaded) R.string.update_install
                        else R.string.update_download_install), enabled = canInstall, primary = true,
                        modifier = Modifier.testTag("updates:install"), action = onInstall)
                }
            }
        }
    }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
}

@Composable
private fun UpdateReleaseMetadata(publishedAt: String, size: Long) {
    val date = publishedAt.substringBefore('T')
    val text = listOfNotNull(date.takeIf { it.isNotBlank() },
        size.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(LocalContext.current, it) }).joinToString(" · ")
    if (text.isNotBlank()) TvText(text, color = Muted, style = MaterialTheme.typography.labelMedium, translate = false)
}

@Composable
internal fun UpdateHeaderAction(version: String, showLabel: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.update_header_version, version.removePrefix("v"))
    if (showLabel) {
        TvAction(label, selected = true, singleLine = true, icon = R.drawable.ic_app_update,
            modifier = Modifier.testTag("updates:header"), action = onClick)
    } else {
        TvIconAction(R.drawable.ic_app_update, label, modifier = Modifier.testTag("updates:header"), action = onClick)
    }
}
