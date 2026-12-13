package tv.torrframe.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import tv.torrframe.core.performance.MotionLevel

private val entranceEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)

private class PreviousContent<T>(var key: T)

/** Animate the active screen without keeping a second focus tree or another list mounted. */
@Composable
internal fun <T> contentEntrance(
    key: T,
    enabled: Boolean = true,
    direction: (previous: T, current: T) -> Int = { _, _ -> 0 },
): Modifier {
    val history = remember { PreviousContent(key) }
    val motion = if (enabled && LocalAnimationsEnabled.current) LocalPerformance.current.motion else MotionLevel.Off
    val change = remember(key, motion) {
        history.key.takeIf { it != key && motion != MotionLevel.Off }?.let {
            Animatable(0f) to direction(it, key)
        }
    }
    SideEffect { history.key = key }
    if (change == null) return Modifier

    val (progress, directionSign) = change
    val fullMotion = motion == MotionLevel.Full
    LaunchedEffect(progress) {
        // Give the newly mounted tab a frame to lay out before starting its entrance.
        if (directionSign != 0) withFrameNanos { }
        val duration = when {
            fullMotion -> 220
            directionSign != 0 -> 160
            else -> 110
        }
        progress.animateTo(1f, tween(duration, easing = entranceEasing))
    }
    val animating by remember(progress) { derivedStateOf { progress.value < 1f } }
    if (!animating) return Modifier

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val offset = if (fullMotion && directionSign != 0) {
        val travel = if (LocalTvLayout.current.television) 20.dp else 12.dp
        with(LocalDensity.current) { travel.toPx() } * directionSign * if (rtl) -1 else 1
    } else 0f
    val initialAlpha = if (fullMotion || directionSign != 0) .55f else .72f
    return Modifier.graphicsLayer {
        // Avoid allocating an offscreen render target for this brief transition.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = initialAlpha + (1f - initialAlpha) * progress.value
        translationX = offset * (1f - progress.value)
    }
}
