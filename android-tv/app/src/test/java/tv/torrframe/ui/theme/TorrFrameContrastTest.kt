package tv.torrframe.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.torrframe.core.storage.UiAccent

class TorrFrameContrastTest {
    @Test fun chosenAccentsStayReadableOnBothPalettes() {
        for (palette in listOf(DarkPalette, LightPalette)) {
            for ((name, value) in UiAccent.colors) {
                val seed = Color(value)
                val primary = contrastingTone(seed, palette.container, 3f)
                val focus = contrastingTone(seed, palette.secondary, 3f)
                val text = contrastingTone(seed, palette.secondary, 4.5f)
                assertTrue("$name action surface", contrast(primary, palette.container) >= 3f)
                assertTrue("$name action label", contrast(onColor(primary), primary) >= 4.5f)
                assertTrue("$name focus outline", contrast(focus, palette.secondary) >= 3f)
                assertTrue("$name accent text", contrast(text, palette.secondary) >= 4.5f)
            }
        }
    }
}
