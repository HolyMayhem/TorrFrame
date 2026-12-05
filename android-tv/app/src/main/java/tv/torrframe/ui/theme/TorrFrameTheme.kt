package tv.torrframe.ui.theme

import tv.torrframe.core.device.LocalDeviceProfile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Density
import tv.torrframe.core.storage.UiScale
import tv.torrframe.core.storage.UiAccent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme

object TvDimensions {
    val screenInset = 24.dp
    val sectionGap = 16.dp
    val actionHeight @Composable get() = if (LocalDeviceProfile.current.television) 36.dp else 48.dp
    val gap = 12.dp
    val cardRadius = 6.dp
    val buttonRadius = 10.dp
    val posterWidth = 128.dp
}
data class TvLayout(val narrow: Boolean, val short: Boolean, val libraryColumns: Int,
    val television: Boolean = true, val compact: Boolean = false) {
    val screenInset get() = if (television) {
        if (narrow) 20.dp else TvDimensions.screenInset
    } else if (compact) 12.dp else 20.dp
    val sectionGap get() = if(short) 12.dp else TvDimensions.sectionGap
    val panelPadding get() = if(short) 16.dp else 20.dp
}
fun tvLayoutFor(widthDp: Int, heightDp: Int): TvLayout {
    val inset = if(widthDp < 840) 20 else 24
    val columns = ((widthDp - inset * 2 + 12) / 140).coerceIn(3, 8)
    return TvLayout(widthDp < 840, heightDp < 500, columns)
}
internal fun handheldLayoutFor(widthDp: Int, heightDp: Int): TvLayout {
    val compact = widthDp < 600
    val inset = if (compact) 12 else 20
    val minPosterWidth = if (compact) 112 else 132
    val columns = ((widthDp - inset * 2 + 12) / (minPosterWidth + 12)).coerceIn(2, 8)
    return TvLayout(widthDp < 840, heightDp < 500, columns, television = false, compact = compact)
}

val LocalTvLayout = staticCompositionLocalOf { tvLayoutFor(960, 540) }
data class TvPalette(val background: Color, val surface: Color, val muted: Color,
    val text: Color, val secondary: Color, val outline: Color)
val DarkPalette = TvPalette(Color(0xFF151516), Color(0xFF222224), Color(0xFFA8A7AC),
    Color(0xFFF3F1EC), Color(0xFF2D2D30), Color(0xFF3A3A3E))
val LightPalette = TvPalette(Color(0xFFF5F7F5), Color.White, Color(0xFF586358),
    Color(0xFF172117), Color(0xFFEAF0EA), Color(0xFFCCD5CC))
val LocalTvPalette = staticCompositionLocalOf { DarkPalette }
val Background: Color @Composable get() = LocalTvPalette.current.background
val Surface: Color @Composable get() = LocalTvPalette.current.surface
val Muted: Color @Composable get() = LocalTvPalette.current.muted
val TextPrimary: Color @Composable get() = LocalTvPalette.current.text
val SurfaceSecondary: Color @Composable get() = LocalTvPalette.current.secondary
val Outline: Color @Composable get() = LocalTvPalette.current.outline
val LocalAccent = staticCompositionLocalOf { Color(0xFF008800) }
val Accent: Color @Composable get() = LocalAccent.current
val OnAccent: Color @Composable get() = if (Accent.luminance() > .179f) Color(0xFF101114) else Color.White
val FocusBorderColor: Color @Composable get() = if (Accent.luminance() > .9f && Surface.luminance() > .5f) TextPrimary else Accent
val AccentText: Color @Composable get() {
    val a = Accent.luminance(); val b = Surface.luminance()
    return if ((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 3f) Accent else TextPrimary
}
val LocalAnimationsEnabled = staticCompositionLocalOf { true }
internal val LocalPerformance = staticCompositionLocalOf { tv.torrframe.core.performance.PerformancePolicy() }
@Composable internal fun motionDuration(ms: Int): Int = when (LocalPerformance.current.motion) {
    tv.torrframe.core.performance.MotionLevel.Off -> 0
    tv.torrframe.core.performance.MotionLevel.Reduced -> ms / 2
    tv.torrframe.core.performance.MotionLevel.Full -> ms
}
val Positive = Color(0xFF90B78E)

@Composable fun TorrFrameTheme(uiScalePercent: Int = UiScale.DEFAULT, light: Boolean = false,
    accent: String = UiAccent.DEFAULT, animationsEnabled: Boolean = true,
    performance: tv.torrframe.core.performance.PerformancePolicy = tv.torrframe.core.performance.PerformancePolicy(),
    content: @Composable () -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val platformDensity = LocalDensity.current
    val density = Density(platformDensity.density * UiScale.factor(uiScalePercent), platformDensity.fontScale)
    val widthDp = if(window.width > 0) with(density) { window.width.toDp().value.toInt() } else 960
    val heightDp = if(window.height > 0) with(density) { window.height.toDp().value.toInt() } else 540
    val television = LocalDeviceProfile.current.television
    val layout = if (television) tvLayoutFor(widthDp, heightDp) else handheldLayoutFor(widthDp, heightDp)
    val headingScale = if(layout.short) .92f else 1f
    // Changing density causes an actual reflow: smaller controls expose more content.
    CompositionLocalProvider(LocalDensity provides density, LocalTvLayout provides layout,
        LocalPerformance provides performance,
        LocalAnimationsEnabled provides (animationsEnabled && performance.motion != tv.torrframe.core.performance.MotionLevel.Off),
        LocalTvPalette provides if (light) LightPalette else DarkPalette,
        LocalAccent provides Color(UiAccent.colors.getValue(UiAccent.normalized(accent)))) {
    val colors = if (light) lightColorScheme() else darkColorScheme()
    MaterialTheme(colorScheme = colors.copy(
        primary = Accent, onPrimary = OnAccent,
        background = Background, surface = Surface,
        onBackground = TextPrimary, onSurface = TextPrimary,
        surfaceVariant = SurfaceSecondary, onSurfaceVariant = Muted
    ), typography = Typography(
        displaySmall = TextStyle(fontSize = (28 * headingScale).sp, lineHeight = (34 * headingScale).sp, fontWeight = FontWeight.SemiBold),
        headlineMedium = TextStyle(fontSize = (24 * headingScale).sp, lineHeight = (30 * headingScale).sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = TextStyle(fontSize = (20 * headingScale).sp, lineHeight = (26 * headingScale).sp, fontWeight = FontWeight.Medium),
        titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
        labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    )) {
        // MaterialTheme supplies a palette; plain Text also needs an inherited content color.
        CompositionLocalProvider(LocalContentColor provides TextPrimary) {
            tv.torrframe.ui.sound.UiSoundFeedback {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge, content)
            }
        }
    }
    }
}
