package tv.torrframe.core.telemetry

import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import tv.torrframe.MainActivity
import tv.torrframe.TorrFrameApplication
import java.io.File
import java.util.UUID

class TelemetryStorageDeviceTest {
    @Test fun debugAndProductionAreStoredSeparatelyInNoBackupDirectory() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(0, target.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val sandbox = File(target.noBackupFilesDir, "telemetry-test-${System.nanoTime()}").apply { mkdir() }
        val context = object : ContextWrapper(target) { override fun getNoBackupFilesDir() = sandbox }
        try {
            val debug = TelemetryPreferences(context,true)
            val release = TelemetryPreferences(context,false)
            val debugId = UUID.randomUUID().toString()
            val releaseId = UUID.randomUUID().toString()
            debug.write(TelemetryState(TelemetryConsent.Enabled,true,debugId))
            assertNull(release.read().id)
            release.write(TelemetryState(TelemetryConsent.Enabled,true,releaseId))
            assertEquals(debugId,TelemetryPreferences(context,true).read().id)
            assertEquals(releaseId,TelemetryPreferences(context,false).read().id)
            assertEquals(setOf("telemetry-debug.json","telemetry-production.json"), sandbox.list()!!.toSet())
            debug.write(TelemetryState(TelemetryConsent.Disabled,true))
            assertNull(debug.read().id)
            assertFalse(File(sandbox,"telemetry-debug.json").readText().contains(debugId))
            assertEquals(releaseId,release.read().id)
        } finally { sandbox.deleteRecursively() }
    }
}

class TelemetryPrivacyDeviceTest {
    @get:Rule val tv = createAndroidComposeRule<MainActivity>()

    private fun node(tag: String) = tv.onNodeWithTag(tag)
    private fun exists(tag: String) = tv.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun focusAndClick(tag: String) {
        node(tag).performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
    }
    private fun press(key: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
        tv.waitForIdle()
    }
    private fun capture(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        checkNotNull(screenshot)
        File(context.cacheDir,name).outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
        screenshot.recycle()
    }

    @Test fun settingsSubsectionsRestoreFocusOnBack() {
        val device = (tv.activity.application as TorrFrameApplication).graph
        tv.waitUntil(20_000) { exists("setup:skip") || exists("nav:Settings") }
        if (exists("setup:skip")) focusAndClick("setup:skip")
        tv.waitUntil(16_000) { exists("nav:Settings") }
        org.junit.Assume.assumeTrue(tv.activity.packageManager.hasSystemFeature("android.software.leanback"))
        focusAndClick("nav:Settings")
        focusAndClick("settings:category:Search")
        val provider = "settings:category:Prowlarr"
        node("settings:detail:Search").performScrollToNode(hasTestTag(provider))
        capture("settings-search.png")
        focusAndClick(provider)
        node("settings:detail:Prowlarr").assertExists()
        capture("settings-prowlarr.png")
        press(KeyEvent.KEYCODE_BACK)
        node(provider).assertIsFocused()
        press(KeyEvent.KEYCODE_BACK)
        node("settings:category:Search").assertIsFocused()
        node("settings:categories").performScrollToNode(hasTestTag("settings:category:Performance"))
        focusAndClick("settings:category:Performance")
        val app = node("settings:detail:Performance")
        app.assertExists()
        capture("settings-app.png")
        app.performScrollToNode(hasTestTag("performance:profile:Automatic"))
        node("performance:profile:Automatic").assertIsDisplayed()
        press(KeyEvent.KEYCODE_BACK)
        node("settings:category:Performance").assertIsFocused()
        node("settings:categories").performScrollToNode(hasTestTag("settings:category:Catalog"))
        focusAndClick("settings:category:Catalog")
        val previous = device.settings.state.value.metadataOrder
        val first = previous.first()
        try {
            node("settings:detail:Catalog").performScrollToNode(hasTestTag("priority:$first"))
            focusAndClick("priority:$first")
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            tv.waitUntil(5_000) { device.settings.state.value.metadataOrder.getOrNull(1) == first }
            node("priority:$first").assertIsFocused()
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            capture("settings-metadata.png")
        } finally {
            kotlinx.coroutines.runBlocking { device.settings.update { it.copy(metadataOrder = previous) } }
        }
        press(KeyEvent.KEYCODE_BACK)
        focusAndClick("settings:category:TorrServer")
        node("settings:detail:TorrServer").performScrollToNode(hasTestTag("server:diagnostics"))
        val speed = node("server:diagnostics")
        val response = node("server:diagnostics-result")
        focusAndClick("server:diagnostics")
        tv.waitUntil(20_000) { exists("server:latency") }
        val resultBounds = response.fetchSemanticsNode().boundsInRoot
        assertTrue("Speed result should appear to the right of its button",
            resultBounds.left >= speed.fetchSemanticsNode().boundsInRoot.right)
        capture("settings-speed.png")
        assertTrue(device.ready.isCompleted)
    }

    @Test fun privacyShowsPreviewWithoutChangingConsent() {
        tv.waitUntil(20_000) { exists("setup:skip") || exists("nav:Settings") }
        if (exists("setup:skip")) focusAndClick("setup:skip")
        tv.waitUntil(16_000) { exists("nav:Settings") }
        assertFalse(exists("telemetry:offer:decline"))
        assertFalse(exists("setup:privacy:decline"))
        focusAndClick("nav:Settings")
        val category = "settings:category:Privacy"
        node("settings:categories").performScrollToNode(hasTestTag(category))
        focusAndClick(category)
        val graph = (tv.activity.application as TorrFrameApplication).graph
        val about = node("settings:detail:Privacy")
        about.performScrollToNode(hasTestTag("telemetry:toggle"))
        node("telemetry:toggle").assertIsDisplayed()
        val consent = graph.telemetry.consent.value
        about.performScrollToNode(hasTestTag("telemetry:reset"))
        if (consent == TelemetryConsent.Enabled) node("telemetry:reset").assertIsEnabled()
        else node("telemetry:reset").assertIsNotEnabled()
        about.performScrollToNode(hasTestTag("telemetry:preview"))
        node("telemetry:preview").performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        capture("telemetry-about.png")
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        tv.waitUntil(5000) { exists("telemetry:summary") }
        node("telemetry:first-section").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        node("telemetry:first-section").assertIsNotFocused()
        tv.onAllNodes(hasText("installationID", substring = true)).assertCountEquals(0)
        assertEquals(consent, graph.telemetry.consent.value)
        capture("telemetry-preview.png")
    }

    @Test fun disablingUsageStatisticsRequiresWaitingAndExplicitConfirmation() {
        val graph = (tv.activity.application as TorrFrameApplication).graph
        tv.waitUntil(20_000) { exists("setup:skip") || exists("nav:Settings") }
        if (exists("setup:skip")) focusAndClick("setup:skip")
        tv.waitUntil(16_000) { exists("nav:Settings") }
        val previouslyEnabled = graph.telemetry.consent.value == TelemetryConsent.Enabled
        try {
            assertTrue(kotlinx.coroutines.runBlocking { graph.telemetry.choose(true) })
            focusAndClick("nav:Settings")
            val category = "settings:category:Privacy"
            node("settings:categories").performScrollToNode(hasTestTag(category))
            focusAndClick(category)
            node("settings:detail:Privacy").performScrollToNode(hasTestTag("telemetry:toggle"))
            val disable = "telemetry:disable-confirm"
            focusAndClick("telemetry:toggle")
            node(disable).assertIsNotEnabled()
            press(KeyEvent.KEYCODE_BACK)
            assertEquals(TelemetryConsent.Enabled, graph.telemetry.consent.value)
            focusAndClick("telemetry:toggle")
            node(disable).assertIsNotEnabled()
            tv.waitUntil(13_000) {
                try { node(disable).assertIsEnabled(); true } catch (_: AssertionError) { false }
            }
            assertEquals(TelemetryConsent.Enabled, graph.telemetry.consent.value)
            focusAndClick(disable)
            tv.waitUntil(5_000) { graph.telemetry.consent.value == TelemetryConsent.Disabled }
        } finally {
            if (previouslyEnabled) kotlinx.coroutines.runBlocking { graph.telemetry.choose(true) }
        }
    }
}

/** Explicit opt-in to a localhost fixture. The test never uses the app's real ID or preferences. */
class TelemetryLocalWorkerDeviceTest {
    @Test fun sendsTypedPayloadOnlyAfterConsentAndReceivesD1Receipt() = kotlinx.coroutines.runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val configured = args.getString("telemetryLocalUrl").orEmpty()
        org.junit.Assume.assumeTrue(configured.isNotBlank())
        val endpoint = requireNotNull(telemetryEndpoint(configured, true))
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val fixtureState = java.util.concurrent.atomic.AtomicReference(TelemetryState(TelemetryConsent.Disabled, true))
        val fixture = object : TelemetryPersistence {
            override fun read() = fixtureState.get()
            override fun write(state: TelemetryState) { fixtureState.set(state) }
        }
        val owner = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val transport = HttpTelemetryTransport(endpoint)
        val now = System.currentTimeMillis()
        var clock = TelemetryTime(now - 2 * 86_400_000, 1)
        val schema = java.util.concurrent.atomic.AtomicInteger()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val telemetry = TelemetryController(owner, fixture, TelemetryTransport { payload ->
            calls.incrementAndGet()
            schema.set(payload.json().getInt("schemaVersion"))
            transport.send(payload)
        }, { DeviceSnapshot(36,"Google","Android TV Emulator","arm64-v8a","2to3","Android TV") },
            { TelemetryAppearance("ru", "dark", "blue", 100) }, { clock }, 50)
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                telemetry.initialize()
                telemetry.foreground(true)
                kotlinx.coroutines.delay(120)
                assertEquals(0,calls.get())
                assertTrue(telemetry.choose(true))
                telemetry.record(TelemetryFeature.BuiltinPlayer)
                kotlinx.coroutines.withTimeout(3_000) {
                    while (fixtureState.get().days[clock.day] != TelemetryFeature.BuiltinPlayer.bit) kotlinx.coroutines.delay(10)
                }
                telemetry.foreground(false)
                clock = TelemetryTime(now - 86_400_000, 86_400_001)
                telemetry.foreground(true)
                kotlinx.coroutines.withTimeout(8_000) {
                    while (fixtureState.get().successDeviceDay != clock.day) kotlinx.coroutines.delay(20)
                }
                assertEquals(1,calls.get())
                assertFalse(clock.day.minusDays(1) in fixtureState.get().days)
                assertEquals(1, schema.get())
                assertTrue(fixtureState.get().extended)
                assertTrue(telemetry.reset())
                telemetry.record(setOf(TelemetryFeature.Prowlarr), setOf(TelemetryCounter.Searches, TelemetryCounter.SearchResults))
                kotlinx.coroutines.withTimeout(3_000) {
                    while (fixtureState.get().counts[clock.day]?.get(TelemetryCounter.Searches) == null)
                        kotlinx.coroutines.delay(10)
                }
                telemetry.foreground(false)
                clock = TelemetryTime(now, 2 * 86_400_000L + 1)
                telemetry.foreground(true)
                kotlinx.coroutines.withTimeout(8_000) {
                    while (fixtureState.get().successDeviceDay != clock.day) kotlinx.coroutines.delay(20)
                }
                assertEquals(2, schema.get())
                assertEquals(2, calls.get())
                assertFalse(clock.day.minusDays(1) in fixtureState.get().days)
            }
        } finally { owner.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    }
}
