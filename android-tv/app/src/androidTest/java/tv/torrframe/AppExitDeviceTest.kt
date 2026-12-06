package tv.torrframe

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.torrframe.core.server.ServerState
import tv.torrframe.features.player.PlaybackService
import tv.torrframe.phoneRemote.server.PhoneRemoteStatus

@RunWith(AndroidJUnit4::class)
class AppExitDeviceTest {
    @Test fun exitStopsAnExistingPlaybackServiceAndLeavesPreferencesUntouched() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TorrFrameApplication
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            app.graph.ready.await()
            val before = app.graph.settings.state.value
            activity.onActivity { it.startService(Intent(it, PlaybackService::class.java)) }
            withTimeout(10_000) {
                while (!app.graph.server.playbackOwned) delay(50)
            }
            assertTrue(withContext(Dispatchers.Main.immediate) { app.graph.closeSession() })
            assertFalse(app.graph.server.playbackOwned)
            assertFalse(app.graph.playback.state.value.active)
            assertEquals(ServerState.Stopped, app.graph.server.state.value)
            assertEquals(PhoneRemoteStatus.Disabled, app.graph.phoneRemote.state.value.status)
            val after = app.graph.settings.state.value
            assertEquals(before.startOnBoot, after.startOnBoot)
            assertEquals(before.lanAccess, after.lanAccess)
            assertEquals(before.localServerPaused, after.localServerPaused)
        }
    }
}
