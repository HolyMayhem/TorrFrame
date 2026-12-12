package tv.torrframe.features.settings

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import tv.torrframe.MainActivity
import java.io.File
import kotlin.math.roundToInt

class SettingsBackdropDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun keepsTheLeftSharpAndSpreadsEdgesWithoutCopies() {
        val reveal = mutableFloatStateOf(0f)
        val panelStart = mutableFloatStateOf(.76f)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                it.setContent {
                    Canvas(Modifier.fillMaxSize().testTag("backdrop:scene").settingsBackdrop(panelStart.floatValue, reveal.floatValue, 22f)) {
                        drawRect(Color.Black)
                        for (x in listOf(.20f, .60f, .86f)) {
                            drawRect(Color.White, Offset(size.width * x - 5f, size.height * .25f),
                                Size(11f, size.height * .5f))
                        }
                    }
                }
            }

            val scene = compose.onNodeWithTag("backdrop:scene")
            val sharp = scene.captureToImage()
            compose.runOnIdle { reveal.floatValue = 1f }
            compose.waitUntil(7_000) {
                val current = scene.captureToImage().toPixelMap()
                current[(current.width * .86f).roundToInt(), current.height / 2].red < .85f
            }
            val softened = scene.captureToImage()
            val pixels = softened.toPixelMap()
            val y = pixels.height / 2
            val left = (pixels.width * .20f).roundToInt()
            val middle = (pixels.width * .60f).roundToInt()
            val right = (pixels.width * .86f).roundToInt()
            assertTrue("The background well left of the drawer stays sharp", pixels[left, y].red > .94f)
            assertTrue("The blur spreads a white edge into neighboring dark pixels", pixels[right + 10, y].red > .025f)
            assertTrue("The effect gets stronger toward the drawer", pixels[middle, y].red > pixels[right, y].red + .05f)
            val peak = (right - 6..right + 6).maxBy { pixels[it, y].red }
            for (direction in listOf(-1, 1)) {
                var previous = pixels[peak, y].red
                for (offset in 1..minOf(60, pixels.width / 12)) {
                    val value = pixels[peak + direction * offset, y].red
                    assertTrue("A blurred edge must fade without a displaced copy (offset $offset)", value <= previous + .035f)
                    previous = value
                }
            }
            compose.runOnIdle { panelStart.floatValue = .52f }
            compose.waitUntil(7_000) {
                scene.captureToImage().toPixelMap()[middle, y].red < pixels[middle, y].red - .15f
            }
            compose.runOnIdle { panelStart.floatValue = .76f }
            compose.waitUntil(7_000) {
                scene.captureToImage().toPixelMap()[middle, y].red > pixels[middle, y].red - .04f
            }

            val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
            File(cache, "settings-edge-sharp.png").outputStream().use { sharp.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(cache, "settings-edge-blurred.png").outputStream().use { softened.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
