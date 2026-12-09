package tv.torrframe.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tv.torrframe.ui.sound.UiDialog as Dialog
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import tv.torrframe.R
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import tv.torrframe.ui.theme.*
import tv.torrframe.core.models.LibraryItem

enum class TorrFrameActionStyle { Tonal, Outlined, Text }

@Composable fun TvAction(label: String, enabled: Boolean = true, modifier: Modifier = Modifier,
    primary: Boolean = false, selected: Boolean = false, translate: Boolean = true, destructive: Boolean = false,
    @androidx.annotation.DrawableRes icon: Int? = null, singleLine: Boolean = false,
    style: TorrFrameActionStyle = TorrFrameActionStyle.Tonal, segmentShape: androidx.compose.ui.graphics.Shape? = null,
    action: () -> Unit) {
    val filled = primary || destructive
    val shape = segmentShape ?: when {
        filled -> TorrFrameShapes.primaryAction
        style == TorrFrameActionStyle.Outlined -> TorrFrameShapes.outlinedAction
        else -> TorrFrameShapes.tonalAction
    }
    val container = when {
        destructive -> ErrorContainer
        primary -> Accent
        selected -> PrimaryContainer
        style == TorrFrameActionStyle.Tonal -> SurfaceSecondary
        else -> Color.Transparent
    }
    val foreground = when {
        destructive -> OnErrorContainer
        primary -> OnAccent
        selected -> TextPrimary
        style == TorrFrameActionStyle.Text -> AccentText
        else -> TextPrimary
    }
    val motion = rememberTvButtonMotion(enabled, container = container, content = foreground,
        outline = if (style == TorrFrameActionStyle.Outlined && !filled) Outline else Color.Transparent, shape = shape,
        focusedContainer = if (filled || selected) container else SurfaceSecondary,
        focusedContent = if (filled || selected) foreground else TextPrimary,
        focusedOutline = if (filled) foreground else FocusBorderColor,
        restingRadius = if (!filled && segmentShape == null) {
            if (style == TorrFrameActionStyle.Outlined) 12.dp else 16.dp
        } else null)
    motion.LabeledButton(onClick = { motion.activate(); action() }, enabled = enabled,
        modifier = modifier.heightIn(min = TvDimensions.actionHeight).then(motion.modifier)
            .then(motion.pointerClick(enabled, action = action))
            .then(if (selected || segmentShape != null) Modifier.semantics { this.selected = selected } else Modifier),
        shape = shape, padding = PaddingValues(horizontal = TorrFrameSpacing.large, vertical = TorrFrameSpacing.small)) {
        Row(horizontalArrangement = Arrangement.spacedBy(TorrFrameSpacing.small), verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Image(painterResource(it), contentDescription = null,
                colorFilter = ColorFilter.tint(LocalContentColor.current), modifier = Modifier.size(TorrFrameSpacing.labelIcon).testTag("action:icon")) }
            TvText(label, style = MaterialTheme.typography.labelLarge.centerHandheldAction(), translate = translate,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip)
        }
    }
}
@Composable fun TvIconAction(@androidx.annotation.DrawableRes icon: Int, label: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, onHold: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
    iconSize: Dp = TorrFrameSpacing.icon, action: () -> Unit) {
    val shape = TorrFrameShapes.iconAction
    val motion = rememberTvButtonMotion(enabled,
        container = if (primary) Accent else Surface, content = if (primary) OnAccent else TextPrimary,
        outline = Color.Transparent, shape = shape, focusedContainer = SurfaceSecondary,
        focusedContent = TextPrimary, focusedOutline = TextPrimary.copy(alpha = .8f))
    Button(onClick = { motion.activate(); action() }, enabled = enabled,
        onLongClick = onLongClick?.let { { motion.activate(); it() } },
        modifier = modifier.size(TvDimensions.actionHeight).then(motion.modifier).then(
            if (onHold == null) motion.pointerClick(enabled, onLongClick = onLongClick, action = action) else Modifier.holdClick(motion, enabled, onHold, action)),
        shape = ButtonDefaults.shape(shape), contentPadding = PaddingValues(0.dp),
        interactionSource = motion.interactions, colors = motion.colors, border = motion.border,
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Image(painterResource(icon), contentDescription = localize(label),
                colorFilter = ColorFilter.tint(LocalContentColor.current), modifier = Modifier.size(iconSize).then(motion.contentModifier))
        }
    }
}
@Composable fun TvNavItem(label: String, isSelected: Boolean, modifier: Modifier = Modifier, displayLabel: String = label,
    onLongClick: (() -> Unit)? = null, centered: Boolean = false, action: () -> Unit) {
    val shape = TorrFrameShapes.tonalAction
    val selectedSurface = if (isSelected) PrimaryContainer else Color.Transparent
    val motion = rememberTvButtonMotion(shape = shape, container = selectedSurface,
        content = if (isSelected) TextPrimary else Muted,
        focusedContainer = if (isSelected) selectedSurface else SurfaceSecondary, focusedContent = TextPrimary)
    motion.LabeledButton(onClick = { motion.activate(); action() },
        onLongClick = onLongClick?.let { { motion.activate(); it() } },
        modifier = modifier.height(TvDimensions.actionHeight)
            .then(motion.modifier).then(motion.pointerClick(onLongClick = onLongClick, action = action))
            .testTag("nav:$label").semantics { selected = isSelected },
        shape = shape, padding = PaddingValues(horizontal = 16.dp)) {
        Box(if (centered) Modifier.fillMaxWidth() else Modifier, contentAlignment = Alignment.Center) {
            TvText(displayLabel, style = MaterialTheme.typography.titleMedium.centerHandheldAction(), maxLines = 1,
                modifier = motion.contentModifier)
        }
    }
}
@Composable fun TvBackAction(modifier: Modifier = Modifier, action: () -> Unit) {
    val shape = TorrFrameShapes.iconAction
    val motion = rememberTvButtonMotion(shape = shape, sound = tv.torrframe.ui.sound.UiSound.Back)
    Button(onClick = { motion.activate(); action() }, modifier = modifier.size(TvDimensions.actionHeight)
        .then(motion.modifier).then(motion.pointerClick(action = action)),
        shape = ButtonDefaults.shape(shape), contentPadding = PaddingValues(0.dp),
        interactionSource = motion.interactions, colors = motion.colors, border = motion.border,
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_arrow_back), contentDescription = if (LocalUiLanguage.current == "ru") "Назад" else "Back",
                colorFilter = ColorFilter.tint(LocalContentColor.current),
                modifier = Modifier.size(20.dp).then(motion.contentModifier).testTag("back:icon"))
        }
    }
}
@Composable fun SettingsShortcut(modifier: Modifier = Modifier, isOpen: Boolean = false, onHold: (() -> Unit)? = null, open: () -> Unit) {
    TvIconAction(R.drawable.ic_settings, stringResource(R.string.settings_title),
        modifier = modifier.testTag("nav:Settings").semantics { selected = isOpen }, onHold = onHold, action = open)
}
@Composable fun BrandMark(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 24.dp) {
    Image(painterResource(R.drawable.brand_mark), contentDescription = null,
        colorFilter = ColorFilter.tint(TextPrimary), modifier = modifier.size(size))
}
@Composable fun SectionHeading(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvText(title, style = MaterialTheme.typography.headlineMedium)
        if(subtitle != null) TvText(subtitle, color = Muted)
    }
}
@Composable fun InfoPanel(title: String, text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(modifier.background(SurfaceContainer, TorrFrameShapes.card).padding(LocalTvLayout.current.panelPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TvText(title, style = MaterialTheme.typography.headlineSmall)
        TvText(text, color = Muted)
        action()
    }
}
@Composable fun EditField(label: String, value: String, secret: Boolean = false, modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text, russian: Boolean = false, onValue: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Column(modifier.testTag("field-group:$label"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvText(label, color = Muted, style = MaterialTheme.typography.labelLarge)
        TvAction(if (value.isBlank()) { stringResource(R.string.field_enter, localize(label)) } else if(secret) "••••••••" else value,
            modifier = Modifier.fillMaxWidth().testTag("field:$label"), translate = value.isBlank(),
            style = TorrFrameActionStyle.Outlined) { editing = true }
    }
    if (editing) TextEditor(label, value, secret, keyboardType, { editing = false }, russian) { onValue(it); editing = false }
}
@Composable fun TextEditor(title: String, initial: String, secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text, dismiss: () -> Unit, russian: Boolean = false,
    onEdit: ((String) -> Unit)? = null, save: (String) -> Unit) {
    val field = rememberTextFieldState(initialText = initial.take(4096))
    val focus = remember { FocusRequester() }; val doneFocus = remember { FocusRequester() }
    val hardwareKeyboard = if (LocalTvLayout.current.television)
        LocalConfiguration.current.keyboard != Configuration.KEYBOARD_NOKEYS
    else tv.torrframe.core.device.LocalDeviceProfile.current.input.keyboard
    val currentOnEdit by rememberUpdatedState(onEdit)
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { currentOnEdit?.invoke(it) } }
    val television = LocalTvLayout.current.television
    var fieldFocused by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = dismiss) {
        val keyboard = LocalSoftwareKeyboardController.current
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(if (television) .8f else 1f).background(SurfaceContainer, TorrFrameShapes.dialog).padding(TorrFrameSpacing.panel),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TvText(title, style = MaterialTheme.typography.headlineSmall)
            val fieldModifier = Modifier.fillMaxWidth().onFocusChanged { fieldFocused = it.isFocused }
                .background(Surface, TorrFrameShapes.field)
                .border(if (fieldFocused) TorrFrameSpacing.focusOutline else TorrFrameSpacing.outline,
                    if (fieldFocused) FocusBorderColor else OutlineVariant, TorrFrameShapes.field)
                .padding(TorrFrameSpacing.medium).focusRequester(focus).testTag("dialog:editor").onPreviewKeyEvent { event ->
                    if(television && event.key == Key.DirectionDown) {
                        if(event.type == KeyEventType.KeyDown) { keyboard?.hide(); doneFocus.requestFocus() }
                        true
                    } else false
                }
            val options = KeyboardOptions(keyboardType = if(secret) KeyboardType.Password else keyboardType,
                autoCorrectEnabled = false, imeAction = ImeAction.Done, showKeyboardOnFocus = !hardwareKeyboard)
            val finishEditing = KeyboardActionHandler {
                keyboard?.hide()
                if (television) doneFocus.requestFocus() else save(field.text.toString())
            }
            if(secret) BasicSecureTextField(state = field, modifier = fieldModifier,
                inputTransformation = InputTransformation.maxLength(4096),
                keyboardOptions = options, onKeyboardAction = finishEditing,
                textObfuscationMode = TextObfuscationMode.Hidden,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary), cursorBrush = SolidColor(FocusBorderColor))
            else BasicTextField(state = field, modifier = fieldModifier,
                inputTransformation = InputTransformation.maxLength(4096), lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = options, onKeyboardAction = finishEditing,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary), cursorBrush = SolidColor(FocusBorderColor))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TvBackAction(Modifier.testTag("dialog:cancel")) { keyboard?.hide(); dismiss() }
                TvAction(stringResource(R.string.dialog_done), modifier = Modifier.focusRequester(doneFocus).testTag("dialog:done"), primary = true) { keyboard?.hide(); save(field.text.toString()) }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus(); if(!hardwareKeyboard) keyboard?.show() }
    }
}
@Composable fun TvToggle(label: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val shape = TorrFrameShapes.settingRow
    val motion = rememberTvButtonMotion(container = Color.Transparent, shape = shape, scaleOnPress = false,
        sound = if (checked) tv.torrframe.ui.sound.UiSound.ToggleOff else tv.torrframe.ui.sound.UiSound.ToggleOn)
    motion.LabeledButton(onClick = { motion.activate(); onChange(!checked) },
        modifier = modifier.then(motion.modifier).then(motion.pointerClick { onChange(!checked) })
            .fillMaxWidth().heightIn(min = TvDimensions.actionHeight)
            .semantics { role = Role.Switch; toggleableState = if (checked) ToggleableState.On else ToggleableState.Off },
        shape = shape, padding = PaddingValues(horizontal = TorrFrameSpacing.medium, vertical = TorrFrameSpacing.xs)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TorrFrameSpacing.large)) {
            TvText(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            // The whole row owns the toggle semantics, touch and D-pad focus.
            key(if (LocalAnimationsEnabled.current && LocalPerformance.current.motion == tv.torrframe.core.performance.MotionLevel.Full) null else checked) {
                androidx.compose.material3.Switch(checked = checked, onCheckedChange = null,
                    modifier = Modifier.testTag("toggle:track"),
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = OnAccent, checkedTrackColor = Accent,
                        uncheckedThumbColor = Muted, uncheckedTrackColor = SurfaceSecondary,
                        uncheckedBorderColor = Outline))
            }
        }
    }
}
@Composable fun ChoiceRow(values: List<String>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(TorrFrameSpacing.segmentGap),
        verticalArrangement = Arrangement.spacedBy(TorrFrameSpacing.small)) {
        values.forEachIndexed { index, value ->
            TvAction(value, modifier = Modifier.semantics { role = Role.RadioButton },
                selected = value == selected, segmentShape = TorrFrameShapes.segment(index, values.size)) {
                onSelect(value)
            }
        }
    }
}
@Composable fun Poster(item: LibraryItem, modifier: Modifier = Modifier, focused: () -> Unit = {}, onLongClick: (() -> Unit)? = null, open: () -> Unit) {
    val sounds = tv.torrframe.ui.sound.rememberUiSounds()
    var imageFailed by remember(item.metadata?.poster) { mutableStateOf(false) }
    val shape = TorrFrameShapes.card
    val touch = if (LocalTvLayout.current.television) Modifier
        else rememberTvButtonMotion(shape = shape).pointerClick(onLongClick = onLongClick, action = open)
    val showFocus = tv.torrframe.core.device.showDirectionalFocus
    var hasFocus by remember { mutableStateOf(false) }
    Card(onClick = { sounds?.play(tv.torrframe.ui.sound.UiSound.Select); open() }, onLongClick = onLongClick, modifier = modifier.onFocusChanged { hasFocus = it.isFocused; if(it.isFocused) focused() }
        .then(touch),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(containerColor = Color.Transparent, contentColor = TextPrimary,
            focusedContainerColor = Color.Transparent, focusedContentColor = TextPrimary),
        border = CardDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        scale = CardDefaults.scale(focusedScale = if (LocalAnimationsEnabled.current && showFocus) 1.03f else 1f, pressedScale = 1f)) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(SurfaceSecondary, shape).clip(shape)
                .border(2.dp, if (hasFocus && showFocus) FocusBorderColor else Color.Transparent, shape), contentAlignment = Alignment.Center) {
                if (item.metadata?.poster?.isNotBlank() == true && !imageFailed) AsyncImage(item.metadata.poster,
                    contentDescription = item.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { imageFailed = true })
                else Text(item.title.take(1).uppercase(), style = MaterialTheme.typography.displaySmall, color = Muted)
            }
            Column(Modifier.padding(horizontal = 2.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(listOfNotNull(item.metadata?.year?.toString(), item.metadata?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }).joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall)
                if (item.inProgress && item.duration > 0) Box(Modifier.fillMaxWidth().height(3.dp).background(Muted.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxWidth((item.position.toFloat() / item.duration).coerceIn(0f,1f)).height(3.dp).background(Color.White))
                }
            }
        }
    }
}
@Composable fun TvProgress(value: Float, modifier: Modifier = Modifier) {
    androidx.compose.material3.LinearProgressIndicator(
        progress = { value.coerceIn(0f, 1f) },
        modifier = modifier.fillMaxWidth().height(TorrFrameSpacing.xs),
        color = Accent,
        trackColor = SurfaceSecondary,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable fun Message(value: String) { if(value.isNotBlank()) TvText(value, color = Muted, modifier = Modifier.padding(vertical = 8.dp)) }
@Composable fun Confirm(title: String, text: String, dismiss: () -> Unit, confirmLabel: String = "Remove", destructive: Boolean = false, confirm: () -> Unit) {
    val focus = remember { FocusRequester() }
    val television = LocalTvLayout.current.television
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.width(480.dp).background(SurfaceContainer, TorrFrameShapes.dialog).padding(if (television) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            TvText(title, style = MaterialTheme.typography.headlineSmall)
            TvText(text, color = Muted)
            Row(Modifier.fillMaxWidth().testTag("dialog:confirm:actions"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TvBackAction(Modifier.focusRequester(focus).testTag("dialog:confirm:back"), dismiss)
                TvAction(confirmLabel, modifier = Modifier.height(TvDimensions.actionHeight).testTag("dialog:confirm:delete"),
                    singleLine = true, primary = !destructive, destructive = destructive, action = confirm)
            }
        }; LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
