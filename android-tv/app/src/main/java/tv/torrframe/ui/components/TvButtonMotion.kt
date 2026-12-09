package tv.torrframe.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import tv.torrframe.core.device.LocalDeviceProfile
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonBorder
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.ButtonColors
import androidx.tv.material3.ButtonDefaults
import tv.torrframe.ui.theme.*

internal data class TvButtonMotion(
    val interactions: MutableInteractionSource,
    private val background: Color,
    private val foreground: Color,
    private val outline: Border,
    val shape: Shape,
    val modifier: Modifier,
    val contentModifier: Modifier,
    val activate: () -> Unit,
) {
    val colors: ButtonColors
        @Composable get() = ButtonDefaults.colors(containerColor = background, contentColor = foreground,
            focusedContainerColor = background, focusedContentColor = foreground,
            pressedContainerColor = background, pressedContentColor = foreground,
            disabledContainerColor = background, disabledContentColor = foreground)

    val border: ButtonBorder
        @Composable get() = ButtonDefaults.border(border = outline, focusedBorder = outline, pressedBorder = outline,
            disabledBorder = outline, focusedDisabledBorder = outline)

    @Composable
    fun LabeledButton(onClick: () -> Unit, modifier: Modifier, shape: Shape, padding: PaddingValues,
        enabled: Boolean = true, onLongClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
        val buttonShape = if (this.shape == shape) shape else this.shape
        if (LocalTvLayout.current.television) {
            Button(onClick = onClick, modifier = modifier, onLongClick = onLongClick, enabled = enabled,
                shape = ButtonDefaults.shape(buttonShape), contentPadding = padding,
                interactionSource = interactions, colors = colors, border = border,
                scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f)) { content() }
        } else {
            Surface(onClick = onClick, onLongClick = onLongClick, enabled = enabled, interactionSource = interactions,
                modifier = modifier.defaultMinSize(minWidth = 58.dp, minHeight = TvDimensions.actionHeight)
                    .semantics { role = Role.Button },
                shape = ClickableSurfaceDefaults.shape(buttonShape),
                colors = ClickableSurfaceDefaults.colors(containerColor = background, contentColor = foreground,
                    focusedContainerColor = background, focusedContentColor = foreground,
                    pressedContainerColor = background, pressedContentColor = foreground,
                    disabledContainerColor = background, disabledContentColor = foreground),
                border = ClickableSurfaceDefaults.border(border = outline, focusedBorder = outline, pressedBorder = outline,
                    disabledBorder = outline, focusedDisabledBorder = outline),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f)) {
                Box(Modifier.align(Alignment.Center).padding(padding), contentAlignment = Alignment.Center) { content() }
            }
        }
    }
}

/** Shared visual feedback; TV Material still owns focus, clicks and press cancellation. */
@Composable internal fun rememberTvButtonMotion(
    enabled: Boolean = true,
    container: Color = Surface,
    content: Color = TextPrimary,
    outline: Color = Color.Transparent,
    shape: Shape = TorrFrameShapes.tonalAction,
    focusedContainer: Color = SurfaceSecondary,
    focusedContent: Color = TextPrimary,
    focusedOutline: Color = FocusBorderColor,
    sound: tv.torrframe.ui.sound.UiSound = tv.torrframe.ui.sound.UiSound.Select,
    restingRadius: androidx.compose.ui.unit.Dp? = null,
    scaleOnPress: Boolean = true,
): TvButtonMotion {
    val sounds = tv.torrframe.ui.sound.rememberUiSounds()
    val interactions = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val animations = LocalAnimationsEnabled.current
    val fullMotion = animations && LocalPerformance.current.motion == tv.torrframe.core.performance.MotionLevel.Full
    var clickSerial by remember { mutableIntStateOf(0) }
    var clickPulse by remember { mutableStateOf(false) }
    LaunchedEffect(clickSerial) {
        if (clickSerial > 0 && fullMotion) {
            clickPulse = true
            try { delay(130) } finally { clickPulse = false }
        } else clickPulse = false
    }
    val pressed by interactions.collectIsPressedAsState()
    val visibleFocus = focused && tv.torrframe.core.device.showDirectionalFocus
    val active = enabled && visibleFocus
    val targetContent = if (!enabled) Muted.copy(alpha = .55f) else if (active) focusedContent else content
    val duration = if (animations) motionDuration(200) else 0
    val pressActive = enabled && fullMotion && (pressed || clickPulse)
    val pressScale by animateFloatAsState(if (pressActive && scaleOnPress) .97f else 1f,
        if (fullMotion) spring(dampingRatio = .8f, stiffness = 650f) else tween(0), label = "buttonPress")
    val radius = if (restingRadius != null && fullMotion) {
        val corner by animateDpAsState(if (pressActive) 8.dp else restingRadius,
            spring(dampingRatio = .8f, stiffness = 650f), label = "buttonShape")
        RoundedCornerShape(corner)
    } else shape
    val base = if (!enabled) container.copy(alpha = container.alpha * .45f) else if (active) focusedContainer else container
    val background by animateColorAsState(
        if (enabled && (pressed || clickPulse)) lerp(base, targetContent, .12f) else base,
        tween(duration), label = "buttonBackground")
    val foreground by animateColorAsState(targetContent, tween(duration), label = "buttonContent")
    val borderColor by animateColorAsState(if (visibleFocus) focusedOutline else outline,
        tween(duration), label = "buttonOutline")
    val borderWidth by animateDpAsState(if (visibleFocus) TorrFrameSpacing.focusOutline else TorrFrameSpacing.outline,
        tween(duration), label = "buttonOutlineWidth")
    val border = Border(BorderStroke(borderWidth, borderColor), shape = radius)
    // Every Material interaction state uses the same interpolated values, avoiding color jumps.
    return TvButtonMotion(interactions, background, foreground, border, radius,
        Modifier.onFocusChanged { focused = it.isFocused }.graphicsLayer { scaleX = pressScale; scaleY = pressScale },
        Modifier,
        { if (enabled) { sounds?.play(sound); if (fullMotion) clickSerial++ } })
}

/** TV Material handles DPAD; this also supports clicks in the emulator without losing focus. */
@Composable internal fun TvButtonMotion.pointerClick(enabled: Boolean = true, onLongClick: (() -> Unit)? = null, action: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    val television = LocalDeviceProfile.current.television
    val currentAction by rememberUpdatedState(action)
    val currentLongAction by rememberUpdatedState(onLongClick)
    val currentActivate by rememberUpdatedState(activate)
    return Modifier.focusRequester(focus).pointerInput(enabled, interactions, onLongClick != null, television) {
        detectTapGestures(
            onLongPress = if (onLongClick != null) ({ if (enabled) { currentActivate(); currentLongAction?.invoke() } }) else null,
            onPress = { position ->
                if (television) { inputMode.requestInputMode(InputMode.Keyboard); focus.requestFocus() }
                if (enabled) {
                    val press = PressInteraction.Press(position)
                    interactions.emit(press)
                    var released = false
                    try { released = tryAwaitRelease() }
                    finally { interactions.tryEmit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press)) }
                }
            },
            onTap = { if (enabled) { currentActivate(); currentAction() } })
    }
}
