package tv.torrframe

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import tv.torrframe.core.device.DeviceType
import tv.torrframe.core.performance.*
import tv.torrframe.core.storage.Settings
import tv.torrframe.phoneRemote.api.RemoteSettings

class PerformancePolicyTest {
    private val limitedTv = MemoryBudget(2_000, 700, true, false, DeviceType.TV)

    @Test fun automaticStartsConservativelyAndLowersOptionalWorkDuringPlayback() {
        assertEquals(PerformanceProfile.Automatic, Settings().performance.profile)
        assertFalse(Settings().lanAccess)
        val tv = PerformancePolicy.select(Settings(), limitedTv, false)
        assertEquals(48, tv.torrentCacheMb)
        assertTrue(tv.constrainedDecoder)
        val tablet = MemoryBudget(6_000, 3_000, false, false, DeviceType.Tablet)
        assertTrue(PerformancePolicy.select(Settings(), tablet, false).preload)
        assertFalse(PerformancePolicy.select(Settings(), tablet, true).preload)
        assertEquals(BackgroundLevel.Low, PerformancePolicy.select(Settings(), tablet, true).background)
    }

    @Test fun manualValuesRoundTripIndependentlyAndSurviveTemporaryMemoryPressure() {
        val edits = JSONObject().put("performance", JSONObject()
            .put("profile", "Custom").put("torrentCacheMb", 16).put("imageCacheMb", 32)
            .put("motion", "Full").put("effects", "Full").put("background", "High").put("preload", true))
        val configured = RemoteSettings.edit(Settings(), edits)
        assertEquals(configured.performance, PerformancePreferences.decode(configured.performance.encode()))
        val policy = PerformancePolicy.select(configured, limitedTv, true)
        assertEquals(16, policy.torrentCacheMb)
        assertEquals(MotionLevel.Full, policy.motion)
        assertEquals(MotionLevel.Full, policy.effects)
        assertEquals(32, policy.imageCacheMb)
        assertEquals(BackgroundLevel.High, policy.background)
        val protected = PerformancePolicy.select(configured, limitedTv.copy(critical = true), true)
        assertEquals(8, protected.imageCacheMb)
        assertFalse(protected.preload)
        assertEquals(32, configured.performance.imageCacheMb)
    }
}
