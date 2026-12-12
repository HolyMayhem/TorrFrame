package tv.torrframe.features.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import tv.torrframe.ui.theme.Background
import tv.torrframe.ui.theme.LocalAnimationsEnabled

@Composable
internal fun Modifier.settingsBackdrop(panelStart: Float, reveal: Float, blurDp: Float): Modifier {
    if (reveal <= 0f || blurDp <= 0f) return this
    val edge = 1f - (1f - panelStart.coerceIn(0f, 1f)) * reveal
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) nativeSettingsBlur(edge, reveal, blurDp)
    else cachedSettingsBlur(edge, reveal, blurDp)
}

// Blend a lightly blurred band into a stronger one before the drawer edge.
private data class BlurBand(val start: Float, val end: Float)

// Keep the fade the same physical width at every viewport size.
private fun softBand(edge: Float, density: Float) = BlurBand(edge - 144f * density, edge - 42f * density)
private fun strongBand(edge: Float, density: Float) = BlurBand(edge - 86f * density, edge + 12f * density)
private val fadePositions = floatArrayOf(0f, .25f, .50f, .75f, 1f)
private val fadeOpacity = floatArrayOf(0f, .15625f, .50f, .84375f, 1f)
private const val SoftRadius = .32f

@RequiresApi(31)
private fun Modifier.nativeSettingsBlur(edge: Float, reveal: Float, blurDp: Float) = graphicsLayer {
    val radius = (blurDp * density * reveal).coerceAtLeast(.1f)
    val width = size.width
    if (width > 0) {
        val original = RenderEffect.createOffsetEffect(0f, 0f)
        val soft = maskedNativeBlur(radius * SoftRadius, softBand(edge * width, density))
        val strong = maskedNativeBlur(radius, strongBand(edge * width, density))
        val softened = RenderEffect.createBlendModeEffect(original, soft, AndroidBlendMode.SRC_OVER)
        renderEffect = RenderEffect.createBlendModeEffect(softened, strong, AndroidBlendMode.SRC_OVER).asComposeRenderEffect()
    }
}

@RequiresApi(31)
private fun maskedNativeBlur(radius: Float, band: BlurBand): RenderEffect {
    val mask = LinearGradient(
        band.start, 0f, band.end, 0f,
        IntArray(fadeOpacity.size) { (fadeOpacity[it] * 255).roundToInt() shl 24 }, fadePositions, Shader.TileMode.CLAMP,
    )
    val gaussian = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    return RenderEffect.createBlendModeEffect(gaussian, RenderEffect.createShaderEffect(mask), AndroidBlendMode.DST_IN)
}

@Composable
private fun Modifier.cachedSettingsBlur(edge: Float, reveal: Float, blurDp: Float): Modifier {
    val context = LocalContext.current.applicationContext
    val bg = Background
    val radiusPx = with(LocalDensity.current) { blurDp * density }
    val contentLayer = rememberGraphicsLayer()
    val captureLayer = rememberGraphicsLayer()
    val layerPaint = remember { Paint() }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val captureReady = remember(viewport, bg, radiusPx) { CompletableDeferred<Unit>() }
    val scale = if (viewport == IntSize.Zero) 0f else (384f / maxOf(viewport.width, viewport.height)).coerceAtMost(1f)
    var blurred by remember(captureReady) { mutableStateOf<Pair<ImageBitmap, ImageBitmap>?>(null) }
    val readyAlpha by animateFloatAsState(if (blurred == null) 0f else 1f,
        tween(if (LocalAnimationsEnabled.current) 100 else 0), label = "legacyBlurReady")

    LaunchedEffect(captureReady) {
        if (scale <= 0f) return@LaunchedEffect
        captureReady.await()
        try {
            val bitmap = captureLayer.toImageBitmap().asAndroidBitmap()
            blurred = withContext(Dispatchers.Default) { gaussianSnapshots(context, bitmap, radiusPx * scale) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("SettingsBackdrop", "Older Android backdrop capture failed", failure)
        }
    }

    return onSizeChanged { viewport = it }.drawWithContent {
        if (scale > 0f && !captureReady.isCompleted && size.width == viewport.width.toFloat() &&
            size.height == viewport.height.toFloat()) {
            contentLayer.record { this@drawWithContent.drawContent() }
            drawLayer(contentLayer)
            val sample = IntSize((viewport.width * scale).roundToInt().coerceAtLeast(1),
                (viewport.height * scale).roundToInt().coerceAtLeast(1))
            captureLayer.record(size = sample) {
                scale(sample.width.toFloat() / viewport.width, sample.height.toFloat() / viewport.height, Offset.Zero) {
                    drawLayer(contentLayer)
                }
            }
            captureReady.complete(Unit)
        } else drawContent()

        blurred?.let { (soft, strong) ->
            val opacity = reveal * readyAlpha
            drawBlurBand(soft, softBand(edge * size.width, density), opacity, layerPaint)
            drawBlurBand(strong, strongBand(edge * size.width, density), opacity, layerPaint)
        }
    }
}

private fun DrawScope.drawBlurBand(image: ImageBitmap, band: BlurBand, alpha: Float, paint: Paint) {
    val start = band.start
    val end = band.end
    val left = start.coerceAtLeast(0f)
    if (left >= size.width) return
    val colors = Array(fadePositions.size) { fadePositions[it] to Color.Black.copy(alpha = fadeOpacity[it] * alpha) }
    val mask = Brush.horizontalGradient(*colors, startX = start, endX = end)
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(left, 0f, size.width, size.height), paint)
    try {
        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        drawRect(mask, topLeft = Offset(left, 0f), size = size.copy(width = size.width - left), blendMode = BlendMode.DstIn)
    } finally {
        canvas.restore()
    }
}

@Suppress("DEPRECATION")
private fun gaussianSnapshots(context: Context, captured: Bitmap, radius: Float): Pair<ImageBitmap, ImageBitmap> {
    val bitmap = if (captured.config == Bitmap.Config.ARGB_8888) captured else
        requireNotNull(captured.copy(Bitmap.Config.ARGB_8888, false))
    // The intrinsic is only used on Android 11 and older, where RenderEffect is unavailable.
    val rs = android.renderscript.RenderScript.create(context)
    val resources = ArrayList<android.renderscript.BaseObj>(3)
    try {
        val input = android.renderscript.Allocation.createFromBitmap(rs, bitmap).also(resources::add)
        val output = android.renderscript.Allocation.createTyped(rs, input.type).also(resources::add)
        val gaussian = android.renderscript.ScriptIntrinsicBlur.create(rs, android.renderscript.Element.U8_4(rs))
            .also(resources::add)
        gaussian.setInput(input)
        fun blur(amount: Float): ImageBitmap {
            gaussian.setRadius(amount.coerceIn(.1f, 25f))
            gaussian.forEach(output)
            return Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                .also(output::copyTo).asImageBitmap()
        }
        return blur(radius * SoftRadius) to blur(radius)
    } finally {
        try {
            resources.asReversed().forEach { it.destroy() }
        } finally {
            rs.destroy()
        }
    }
}
