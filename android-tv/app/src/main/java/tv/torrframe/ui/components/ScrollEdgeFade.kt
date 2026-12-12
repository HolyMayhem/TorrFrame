package tv.torrframe.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import tv.torrframe.ui.theme.Background
import tv.torrframe.ui.theme.LocalAnimationsEnabled
import tv.torrframe.ui.theme.LocalPerformance
import tv.torrframe.ui.theme.motionDuration
import tv.torrframe.core.performance.MotionLevel

/** Blend clipped scroll content into its background without an offscreen layer or input overlay. */
@Composable internal fun Modifier.scrollEdgeFade(
    state: ScrollableState,
    vertical: Boolean = false,
    length: Dp = 24.dp,
    background: Color = Background,
): Modifier {
    val effects = LocalPerformance.current.effects
    if (effects == MotionLevel.Off) return this
    val duration = if (LocalAnimationsEnabled.current && effects == MotionLevel.Full) motionDuration(160) else 0
    val backward by animateFloatAsState(if (state.canScrollBackward) 1f else 0f, tween(duration), label = "fadeBackward")
    val forward by animateFloatAsState(if (state.canScrollForward) 1f else 0f, tween(duration), label = "fadeForward")
    val rtl = !vertical && LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawWithCache {
        val extent = if (vertical) size.height else size.width
        val edge = length.toPx().coerceIn(0f, extent / 2f)
        val stops = listOf(1f, .84f, .5f, .16f, 0f).map { background.copy(alpha = background.alpha * it) }
        val startBrush = if (vertical) Brush.verticalGradient(stops, 0f, edge)
            else Brush.horizontalGradient(stops, 0f, edge)
        val endBrush = if (vertical) Brush.verticalGradient(stops.asReversed(), extent - edge, extent)
            else Brush.horizontalGradient(stops.asReversed(), extent - edge, extent)
        val strip = if (vertical) Size(size.width, edge) else Size(edge, size.height)
        val end = if (vertical) Offset(0f, extent - edge) else Offset(extent - edge, 0f)
        onDrawWithContent {
            drawContent()
            if (edge > 0f) {
                val startAlpha = if (rtl) forward else backward
                val endAlpha = if (rtl) backward else forward
                if (startAlpha > 0f) drawRect(startBrush, size = strip, alpha = startAlpha)
                if (endAlpha > 0f) drawRect(endBrush, topLeft = end, size = strip, alpha = endAlpha)
            }
        }
    }
}
