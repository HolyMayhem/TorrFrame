package tv.torrframe

import android.content.res.Configuration
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.device.DeviceType
import tv.torrframe.core.device.classifyDevice
import tv.torrframe.features.player.seekPosition
import tv.torrframe.ui.theme.handheldLayoutFor
import tv.torrframe.ui.theme.tvLayoutFor

class UniversalAndroidTest {
    @Test fun televisionModeAndSystemFeaturesTakePriorityOverTouchAndSize() {
        assertEquals(DeviceType.TV, classifyDevice(Configuration.UI_MODE_TYPE_TELEVISION or
            Configuration.UI_MODE_NIGHT_YES, false, false, 320))
        assertEquals(DeviceType.TV, classifyDevice(Configuration.UI_MODE_TYPE_NORMAL, true, true, 720))
    }

    @Test fun handheldClassificationUsesTouchAndSmallestWidth() {
        val mode = Configuration.UI_MODE_TYPE_NORMAL
        assertEquals(DeviceType.Phone, classifyDevice(mode, false, true, 599))
        assertEquals(DeviceType.Tablet, classifyDevice(mode, false, true, 600))
        assertEquals(DeviceType.Unknown, classifyDevice(mode, false, false, 960))
        assertEquals(DeviceType.Unknown, classifyDevice(mode, false, true, 0))
    }

    @Test fun layoutReflowsAcrossWindowSizes() {
        val phone = handheldLayoutFor(360, 800)
        val phoneLandscape = handheldLayoutFor(800, 360)
        val tablet = handheldLayoutFor(720, 1200)
        val tabletLandscape = handheldLayoutFor(1200, 720)
        assertTrue(phone.compact)
        assertTrue(phoneLandscape.short)
        assertFalse(tablet.compact)
        assertEquals(2, phone.libraryColumns)
        assertTrue(tablet.libraryColumns > phone.libraryColumns)
        assertTrue(tabletLandscape.libraryColumns > tablet.libraryColumns)
        assertEquals(6, tvLayoutFor(960, 540).libraryColumns)
    }

    @Test fun seekUsesTheDrawnTrackAndClampsOutsideIt() {
        assertEquals(0L, seekPosition(2f, 200f, 8f, 60_000))
        assertEquals(30_000L, seekPosition(100f, 200f, 8f, 60_000))
        assertEquals(60_000L, seekPosition(203f, 200f, 8f, 60_000))
        assertEquals(0L, seekPosition(8f, 12f, 8f, 60_000))
        assertEquals(0L, seekPosition(50f, 100f, 8f, 0))
    }
}
