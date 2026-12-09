package tv.torrframe.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

object TorrFrameShapes {
    val small = RoundedCornerShape(8.dp)
    val field = RoundedCornerShape(12.dp)
    val card = RoundedCornerShape(16.dp)
    val panel = RoundedCornerShape(24.dp)
    val dialog = RoundedCornerShape(28.dp)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val primaryAction = CircleShape
    val tonalAction = RoundedCornerShape(16.dp)
    val outlinedAction = RoundedCornerShape(12.dp)
    val iconAction = RoundedCornerShape(14.dp)
    val settingRow = RoundedCornerShape(8.dp)

    fun segment(index: Int, count: Int) = when {
        count <= 1 -> tonalAction
        index == 0 -> RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp, topEnd = 4.dp, bottomEnd = 4.dp)
        index == count - 1 -> RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp)
        else -> RoundedCornerShape(4.dp)
    }
}

object TorrFrameSpacing {
    val xs = 4.dp
    val small = 8.dp
    val medium = 12.dp
    val large = 16.dp
    val panel = 20.dp
    val section = 24.dp
    val dialog = 32.dp
    val segmentGap = 2.dp
    val icon = 20.dp
    val labelIcon = 18.dp
    val outline = 1.dp
    val focusOutline = 2.dp
}

internal fun contrast(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

internal fun contrastingTone(seed: Color, surface: Color, minimum: Float): Color {
    if (contrast(seed, surface) >= minimum) return seed
    val target = if (contrast(Color.White, surface) > contrast(Color.Black, surface)) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(10) {
        val mid = (low + high) / 2f
        if (contrast(lerp(seed, target, mid), surface) >= minimum) high = mid else low = mid
    }
    return lerp(seed, target, high)
}

internal fun onColor(color: Color): Color =
    if (contrast(Color.Black, color) >= contrast(Color.White, color)) Color.Black else Color.White
