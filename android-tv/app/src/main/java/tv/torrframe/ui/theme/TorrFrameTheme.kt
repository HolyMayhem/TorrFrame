package tv.torrframe.ui.theme

import tv.torrframe.core.device.LocalDeviceProfile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.remember
import androidx.compose.material3.MaterialTheme as HandheldMaterialTheme
import androidx.compose.material3.Shapes as HandheldShapes
import androidx.compose.material3.Typography as HandheldTypography
import androidx.compose.material3.darkColorScheme as handheldDarkColors
import androidx.compose.material3.lightColorScheme as handheldLightColors
import androidx.tv.material3.Shapes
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
    val screenInset = TorrFrameSpacing.section
    val sectionGap = TorrFrameSpacing.large
    val actionHeight @Composable get() = if (LocalDeviceProfile.current.television) 36.dp else 48.dp
    val gap = TorrFrameSpacing.medium
    val cardRadius = 16.dp
    val buttonRadius = 12.dp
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
    val text: Color, val secondary: Color, val outline: Color, val container: Color,
    val outlineVariant: Color, val error: Color, val onError: Color)
val DarkPalette = TvPalette(Color(0xFF131316), Color(0xFF1C1C20), Color(0xFFBEBCC5),
    Color(0xFFF2F0F5), Color(0xFF303038), Color(0xFF898692), Color(0xFF26262C),
    Color(0xFF45434D), Color(0xFFAD3044), Color.White)
private val AmoledPalette = DarkPalette.copy(background = Color.Black, surface = Color(0xFF101014),
    secondary = Color(0xFF222228), container = Color(0xFF18181D))
val LightPalette = TvPalette(Color(0xFFF7F6FA), Color(0xFFFFFBFF), Color(0xFF54525C),
    Color(0xFF1C1B21), Color(0xFFE7E5ED), Color(0xFF777481), Color(0xFFF0EEF5),
    Color(0xFFCECAD5), Color(0xFF9D2438), Color.White)
val LocalTvPalette = staticCompositionLocalOf { DarkPalette }
val Background: Color @Composable get() = LocalTvPalette.current.background
val Surface: Color @Composable get() = LocalTvPalette.current.surface
val Muted: Color @Composable get() = LocalTvPalette.current.muted
val TextPrimary: Color @Composable get() = LocalTvPalette.current.text
val SurfaceSecondary: Color @Composable get() = LocalTvPalette.current.secondary
val SurfaceContainer: Color @Composable get() = LocalTvPalette.current.container
val Outline: Color @Composable get() = LocalTvPalette.current.outline
val OutlineVariant: Color @Composable get() = LocalTvPalette.current.outlineVariant
val ErrorContainer: Color @Composable get() = LocalTvPalette.current.error
val OnErrorContainer: Color @Composable get() = LocalTvPalette.current.onError
private data class AccentRoles(val primary: Color, val onPrimary: Color, val text: Color,
    val focus: Color, val container: Color)
private fun accentRoles(seed: Color, palette: TvPalette): AccentRoles {
    val primary = contrastingTone(seed, palette.container, 3f)
    val focus = contrastingTone(seed, palette.secondary, 3f)
    return AccentRoles(primary, onColor(primary), contrastingTone(seed, palette.secondary, 4.5f),
        focus, lerp(palette.secondary, seed, .16f))
}
private val LocalAccentRoles = staticCompositionLocalOf { accentRoles(Color(0xFF008800), DarkPalette) }
val Accent: Color @Composable get() = LocalAccentRoles.current.primary
val OnAccent: Color @Composable get() = LocalAccentRoles.current.onPrimary
val AccentText: Color @Composable get() = LocalAccentRoles.current.text
val FocusBorderColor: Color @Composable get() = LocalAccentRoles.current.focus
val PrimaryContainer: Color @Composable get() = LocalAccentRoles.current.container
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
    amoled: Boolean = false,
    content: @Composable () -> Unit) {
    val window = LocalWindowInfo.current.containerSize
    val platformDensity = LocalDensity.current
    val density = Density(platformDensity.density * UiScale.factor(uiScalePercent), platformDensity.fontScale)
    val widthDp = if(window.width > 0) with(density) { window.width.toDp().value.toInt() } else 960
    val heightDp = if(window.height > 0) with(density) { window.height.toDp().value.toInt() } else 540
    val television = LocalDeviceProfile.current.television
    val layout = if (television) tvLayoutFor(widthDp, heightDp) else handheldLayoutFor(widthDp, heightDp)
    val headingScale = if (layout.short) .92f else 1f
    val palette = when {
        light -> LightPalette
        amoled -> AmoledPalette
        else -> DarkPalette
    }
    val roles = remember(accent, palette) {
        accentRoles(Color(UiAccent.colors.getValue(UiAccent.normalized(accent))), palette)
    }
    val typography = remember(headingScale, television) {
        Typography(
            displaySmall = TextStyle(fontSize = (34 * headingScale).sp, lineHeight = (40 * headingScale).sp, fontWeight = FontWeight.SemiBold),
            headlineMedium = TextStyle(fontSize = (27 * headingScale).sp, lineHeight = (34 * headingScale).sp, fontWeight = FontWeight.SemiBold),
            headlineSmall = TextStyle(fontSize = (22 * headingScale).sp, lineHeight = (28 * headingScale).sp, fontWeight = FontWeight.SemiBold),
            titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = (if (television) 16 else 15).sp, lineHeight = 23.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
            labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
            labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
        )
    }
    val shapes = Shapes(extraSmall = TorrFrameShapes.small, small = TorrFrameShapes.field,
        medium = TorrFrameShapes.card, large = TorrFrameShapes.panel, extraLarge = TorrFrameShapes.dialog)
    val colors = (if (light) lightColorScheme() else darkColorScheme()).copy(
        primary = roles.primary, onPrimary = roles.onPrimary, primaryContainer = roles.container,
        onPrimaryContainer = palette.text, secondaryContainer = palette.secondary, onSecondaryContainer = palette.text,
        background = palette.background, surface = palette.surface, onBackground = palette.text,
        onSurface = palette.text, surfaceVariant = palette.secondary, onSurfaceVariant = palette.muted,
        error = palette.error, onError = palette.onError, surfaceTint = roles.primary,
    )
    val mobileColors = (if (light) handheldLightColors() else handheldDarkColors()).copy(
        primary = roles.primary, onPrimary = roles.onPrimary, primaryContainer = roles.container,
        onPrimaryContainer = palette.text, secondary = palette.muted, onSecondary = palette.surface,
        secondaryContainer = palette.secondary, onSecondaryContainer = palette.text,
        background = palette.background, surface = palette.surface, onBackground = palette.text,
        onSurface = palette.text, surfaceVariant = palette.secondary, onSurfaceVariant = palette.muted,
        surfaceContainer = palette.container, surfaceContainerHigh = palette.secondary,
        outline = palette.outline, outlineVariant = palette.outlineVariant, error = palette.error, onError = palette.onError,
        surfaceTint = roles.primary,
    )
    val mobileShapes = HandheldShapes(shapes.extraSmall, shapes.small, shapes.medium, shapes.large, shapes.extraLarge)
    val mobileTypography = HandheldTypography(displaySmall = typography.displaySmall,
        headlineMedium = typography.headlineMedium, headlineSmall = typography.headlineSmall,
        titleLarge = typography.titleLarge, titleMedium = typography.titleMedium, bodyLarge = typography.bodyLarge,
        bodyMedium = typography.bodyMedium, bodySmall = typography.bodySmall, labelLarge = typography.labelLarge,
        labelMedium = typography.labelMedium)

    CompositionLocalProvider(LocalDensity provides density, LocalTvLayout provides layout,
        LocalPerformance provides performance, LocalTvPalette provides palette, LocalAccentRoles provides roles,
        LocalAnimationsEnabled provides (animationsEnabled && performance.motion != tv.torrframe.core.performance.MotionLevel.Off)) {
        HandheldMaterialTheme(colorScheme = mobileColors, typography = mobileTypography, shapes = mobileShapes) {
            MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes) {
                CompositionLocalProvider(LocalContentColor provides TextPrimary) {
                    tv.torrframe.ui.sound.UiSoundFeedback {
                        ProvideTextStyle(MaterialTheme.typography.bodyLarge, content)
                    }
                }
            }
        }
    }
}
