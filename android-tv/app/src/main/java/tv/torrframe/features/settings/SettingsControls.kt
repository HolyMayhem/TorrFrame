package tv.torrframe.features.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import tv.torrframe.R
import tv.torrframe.core.storage.MetadataPriority
import tv.torrframe.ui.components.TvText
import tv.torrframe.ui.components.rememberTvButtonMotion
import tv.torrframe.ui.components.pointerClick
import tv.torrframe.ui.theme.*
import kotlin.math.roundToInt

@Composable
internal fun SettingsLink(title: String, status: String?, modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = TorrFrameShapes.settingRow,
    @androidx.annotation.DrawableRes icon: Int? = null, description: String? = null, open: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val motion = rememberTvButtonMotion(shape = shape, container = SurfaceContainer, scaleOnPress = false)
    motion.LabeledButton(onClick = { motion.activate(); open() },
        modifier = modifier.fillMaxWidth().heightIn(min = TvDimensions.actionHeight)
            .onFocusChanged { focused = it.isFocused }.then(motion.modifier)
            .then(motion.pointerClick(action = open)),
        shape = shape, padding = PaddingValues(horizontal = TorrFrameSpacing.large, vertical = TorrFrameSpacing.small)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TorrFrameSpacing.medium)) {
            if (icon != null) {
                Box(Modifier.size(32.dp).background(PrimaryContainer, TorrFrameShapes.field), contentAlignment = Alignment.Center) {
                    Image(painterResource(icon), contentDescription = null, colorFilter = ColorFilter.tint(
                        if (focused) TextPrimary else AccentText), modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TorrFrameSpacing.xs)) {
                TvText(title, style = MaterialTheme.typography.titleMedium)
                if (description != null) TvText(description, style = MaterialTheme.typography.bodySmall, color = Muted, translate = false)
                if (status != null) TvText(status, style = MaterialTheme.typography.bodySmall,
                    color = if (description == null) Muted else AccentText, translate = false)
            }
            Image(painterResource(R.drawable.ic_chevron_end), contentDescription = null,
                colorFilter = ColorFilter.tint(Muted), modifier = Modifier.size(TorrFrameSpacing.labelIcon))
        }
    }
}

internal fun settingsRowShape(index: Int, count: Int) = when {
    count <= 1 -> TorrFrameShapes.card
    index == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    index == count - 1 -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
    else -> TorrFrameShapes.settingRow
}

@Composable
internal fun MetadataPriorityControls(values: List<String>, reorder: (String, Int) -> Unit) {
    val order = MetadataPriority.normalized(values)
    val focus = remember { MetadataPriority.defaultOrder.associateWith { FocusRequester() } }
    val inputMode = LocalInputModeManager.current
    var moving by remember { mutableStateOf<String?>(null) }
    var restoreFocus by remember { mutableStateOf<String?>(null) }
    val television = LocalTvLayout.current.television
    val earlier = stringResource(R.string.settings_priority_earlier)
    val later = stringResource(R.string.settings_priority_later)

    LaunchedEffect(order) {
        restoreFocus?.let { focus.getValue(it).requestFocus() }
        restoreFocus = null
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TvText(stringResource(R.string.settings_priority_title), style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stride = with(LocalDensity.current) {
                ((maxWidth + 16.dp) / order.size).toPx().coerceAtLeast(1f)
            }
            Row(Modifier.fillMaxWidth().testTag("priority:chain"), verticalAlignment = Alignment.CenterVertically) {
                order.forEachIndexed { index, provider -> key(provider) {
                    if (index > 0) TvText("→", color = Muted, style = MaterialTheme.typography.labelMedium.copy(textAlign = TextAlign.Center),
                        modifier = Modifier.width(16.dp), translate = false)
                    var drag by remember { mutableFloatStateOf(0f) }
                    val selected = moving == provider
                    val shape = TorrFrameShapes.segment(index, order.size)
                    val motion = rememberTvButtonMotion(shape = shape,
                        container = if (selected) SurfaceSecondary else Surface,
                        outline = if (selected) FocusBorderColor else Outline)
                    fun moveTo(destination: Int): Boolean {
                        if (destination !in order.indices || destination == index) return false
                        if (inputMode.inputMode == InputMode.Keyboard) restoreFocus = provider
                        reorder(provider, destination)
                        return true
                    }

                    motion.LabeledButton(onClick = {
                        motion.activate()
                        moving = if (selected) null else provider
                    }, modifier = Modifier.weight(1f).heightIn(min = TvDimensions.actionHeight)
                        .focusRequester(focus.getValue(provider)).testTag("priority:$provider")
                        .onPreviewKeyEvent { event ->
                            if (!selected || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft -> { moveTo(index - 1); true }
                                Key.DirectionRight -> { moveTo(index + 1); true }
                                Key.DirectionUp, Key.DirectionDown -> { moving = null; false }
                                else -> false
                            }
                        }
                        .pointerInput(order, stride) {
                            detectHorizontalDragGestures(onDragEnd = {
                                val destination = (index + (drag / stride).roundToInt()).coerceIn(order.indices)
                                drag = 0f
                                moving = null
                                moveTo(destination)
                            }, onDragCancel = { drag = 0f; moving = null }) { change, distance ->
                                change.consume()
                                moving = provider
                                drag = (drag + distance).coerceIn(-index * stride, (order.lastIndex - index) * stride)
                            }
                        }
                        .semantics {
                            customActions = buildList {
                                if (index > 0) add(CustomAccessibilityAction(earlier) { moveTo(index - 1) })
                                if (index < order.lastIndex) add(CustomAccessibilityAction(later) { moveTo(index + 1) })
                            }
                        }
                        .zIndex(if (drag == 0f) 0f else 1f)
                        .then(motion.modifier).graphicsLayer { translationX = drag },
                        shape = shape, padding = PaddingValues(horizontal = 2.dp, vertical = 8.dp)) {
                        TvText(if (provider == "Kinopoisk") stringResource(R.string.settings_priority_kinopoisk)
                            else provider, style = MaterialTheme.typography.labelMedium.copy(textAlign = TextAlign.Center),
                            modifier = Modifier.fillMaxWidth(), translate = false)
                    }
                } }
            }
        }
        TvText(stringResource(when {
            moving != null && (television || inputMode.inputMode == InputMode.Keyboard) -> R.string.settings_priority_moving
            television -> R.string.settings_priority_remote
            else -> R.string.settings_priority_touch
        }), color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
