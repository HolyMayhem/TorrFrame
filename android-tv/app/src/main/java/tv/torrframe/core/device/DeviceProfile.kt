package tv.torrframe.core.device

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.compose.runtime.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager

enum class DeviceType { TV, Tablet, Phone, Unknown }

internal fun classifyDevice(uiMode: Int, televisionFeature: Boolean, touch: Boolean, smallestWidthDp: Int): DeviceType =
    when {
        uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION || televisionFeature -> DeviceType.TV
        !touch -> DeviceType.Unknown
        smallestWidthDp >= 600 -> DeviceType.Tablet
        smallestWidthDp > 0 -> DeviceType.Phone
        else -> DeviceType.Unknown
    }

internal data class DeviceHardware(val type: DeviceType, val touch: Boolean) {
    companion object {
        @Suppress("DEPRECATION")
        fun read(context: Context, configuration: Configuration = context.resources.configuration): DeviceHardware {
            val features = context.packageManager
            val tv = features.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
                features.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
            val touch = features.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) ||
                configuration.touchscreen == Configuration.TOUCHSCREEN_FINGER
            return DeviceHardware(classifyDevice(configuration.uiMode, tv, touch, configuration.smallestScreenWidthDp), touch)
        }
    }
}

internal data class DeviceInput(val touch: Boolean, val mouse: Boolean, val keyboard: Boolean, val directional: Boolean)

internal data class DeviceProfile(val type: DeviceType, val input: DeviceInput) {
    val television get() = type == DeviceType.TV
}

internal val LocalDeviceProfile = staticCompositionLocalOf {
    DeviceProfile(DeviceType.TV, DeviceInput(touch = false, mouse = false, keyboard = false, directional = true))
}

internal val showDirectionalFocus: Boolean
    @Composable get() = LocalDeviceProfile.current.television || LocalInputModeManager.current.inputMode != InputMode.Touch

internal fun Activity.applyTelevisionOrientation(): Boolean {
    val television = DeviceHardware.read(this).type == DeviceType.TV
    if (television) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    return television
}

@Composable
internal fun ProvideDeviceProfile(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val hardware = remember(context, configuration) { DeviceHardware.read(context, configuration) }
    val manager = remember(context) { context.getSystemService(InputManager::class.java) }
    var input by remember(manager, hardware.touch) { mutableStateOf(manager.capabilities(hardware.touch)) }
    DisposableEffect(manager, hardware.touch) {
        val listener = object : InputManager.InputDeviceListener {
            private fun refresh() { input = manager.capabilities(hardware.touch) }
            override fun onInputDeviceAdded(deviceId: Int) = refresh()
            override fun onInputDeviceRemoved(deviceId: Int) = refresh()
            override fun onInputDeviceChanged(deviceId: Int) = refresh()
        }
        manager.registerInputDeviceListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { manager.unregisterInputDeviceListener(listener) }
    }
    CompositionLocalProvider(LocalDeviceProfile provides DeviceProfile(hardware.type, input), content = content)
}

private fun InputManager.capabilities(touch: Boolean): DeviceInput {
    val devices = inputDeviceIds.map(::getInputDevice).filterNotNull().filterNot { it.isVirtual }
    return DeviceInput(
        touch = touch || devices.any { it.supportsSource(InputDevice.SOURCE_TOUCHSCREEN) },
        mouse = devices.any { it.supportsSource(InputDevice.SOURCE_MOUSE) || it.supportsSource(InputDevice.SOURCE_TOUCHPAD) },
        keyboard = devices.any { it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC },
        directional = devices.any { it.supportsSource(InputDevice.SOURCE_DPAD) || it.supportsSource(InputDevice.SOURCE_GAMEPAD) },
    )
}

/** Treat the controller's standard confirm/cancel buttons as Android navigation keys. */
abstract class TorrFrameActivity : androidx.activity.ComponentActivity() {
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val key = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_BUTTON_A -> android.view.KeyEvent.KEYCODE_DPAD_CENTER
            android.view.KeyEvent.KEYCODE_BUTTON_B -> android.view.KeyEvent.KEYCODE_BACK
            else -> return super.dispatchKeyEvent(event)
        }
        return super.dispatchKeyEvent(android.view.KeyEvent(event.downTime, event.eventTime, event.action,
            key, event.repeatCount, event.metaState, event.deviceId, event.scanCode, event.flags, event.source))
    }
}
