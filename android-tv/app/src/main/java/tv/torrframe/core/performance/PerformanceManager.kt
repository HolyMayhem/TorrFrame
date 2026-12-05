package tv.torrframe.core.performance

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import coil3.memory.MemoryCache
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import tv.torrframe.core.device.DeviceHardware
import tv.torrframe.core.device.DeviceType
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.SettingsStore

enum class PerformanceProfile { Automatic, Economy, Balanced, Maximum, Custom }
enum class MotionLevel { Off, Reduced, Full }
enum class BackgroundLevel(val pollMs: Long) { Low(45_000), Normal(25_000), High(15_000) }

data class PerformancePreferences(
    val profile: PerformanceProfile = PerformanceProfile.Automatic,
    val imageCacheMb: Int = 24,
    val motion: MotionLevel = MotionLevel.Full,
    val effects: MotionLevel = MotionLevel.Full,
    val preload: Boolean = true,
    val background: BackgroundLevel = BackgroundLevel.Normal,
) {
    fun encode(): String = JSONObject()
        .put("profile", profile.name).put("imageCacheMb", imageCacheMb).put("motion", motion.name)
        .put("effects", effects.name).put("preload", preload).put("background", background.name).toString()

    companion object {
        fun decode(json: String?, fallback: PerformancePreferences = PerformancePreferences()): PerformancePreferences {
            if (json == null) return fallback
            return runCatching {
                val value = JSONObject(json)
                fun <T : Enum<T>> read(key: String, values: List<T>, default: T) =
                    values.firstOrNull { it.name == value.optString(key) } ?: default
                PerformancePreferences(read("profile", PerformanceProfile.entries, fallback.profile),
                    value.optInt("imageCacheMb", fallback.imageCacheMb).coerceIn(8, 96),
                    read("motion", MotionLevel.entries, fallback.motion), read("effects", MotionLevel.entries, fallback.effects),
                    value.optBoolean("preload", fallback.preload), read("background", BackgroundLevel.entries, fallback.background))
            }.getOrDefault(fallback)
        }
    }
}

internal data class MemoryBudget(val totalMb: Long, val availableMb: Long, val lowRam: Boolean, val critical: Boolean, val device: DeviceType)

data class PerformancePolicy(
    val torrentCacheMb: Int = 64,
    val imageCacheMb: Int = 24,
    val motion: MotionLevel = MotionLevel.Full,
    val effects: MotionLevel = MotionLevel.Full,
    val preload: Boolean = true,
    val background: BackgroundLevel = BackgroundLevel.Normal,
    val constrainedDecoder: Boolean = false,
    val goGc: Int = 50,
) {
    val goMemoryMb get() = torrentCacheMb + 128

    internal companion object {
        fun select(settings: Settings, memory: MemoryBudget, playing: Boolean): PerformancePolicy {
            val preferences = settings.performance
            val small = memory.lowRam || memory.totalMb <= if (memory.device == DeviceType.Tablet) 2_500 else 2_200
            val limited = memory.critical || memory.availableMb < 350
            val profile = when (preferences.profile) {
                PerformanceProfile.Automatic -> if (small || limited) PerformanceProfile.Economy else PerformanceProfile.Balanced
                else -> preferences.profile
            }
            val policy = when (profile) {
                PerformanceProfile.Economy -> PerformancePolicy(48, 12, MotionLevel.Reduced, MotionLevel.Reduced, false, BackgroundLevel.Low, goGc = 45)
                PerformanceProfile.Maximum -> PerformancePolicy(128, 48, background = BackgroundLevel.High, goGc = 65)
                PerformanceProfile.Custom -> PerformancePolicy(settings.cacheMb, preferences.imageCacheMb, preferences.motion,
                    preferences.effects, preferences.preload, preferences.background)
                else -> PerformancePolicy()
            }
            return policy.copy(
                motion = if (settings.animationsEnabled) policy.motion else MotionLevel.Off,
                imageCacheMb = if (memory.critical) minOf(8, policy.imageCacheMb) else policy.imageCacheMb,
                preload = policy.preload && !memory.critical && (!playing || preferences.profile != PerformanceProfile.Automatic),
                background = if (memory.critical || (playing && preferences.profile == PerformanceProfile.Automatic)) BackgroundLevel.Low else policy.background,
                constrainedDecoder = small,
            )
        }
    }
}

internal class PerformanceManager(private val app: Application, private val settings: SettingsStore, private val scope: CoroutineScope) {
    private val activity = app.getSystemService(ActivityManager::class.java)
    private val hardware = DeviceHardware.read(app).type
    private val memory = MutableStateFlow(readMemory())
    private val playback = MutableStateFlow(false)
    val state = combine(settings.state, memory, playback, PerformancePolicy::select)
        .stateIn(scope, SharingStarted.Eagerly, current())

    fun current() = PerformancePolicy.select(settings.state.value, memory.value, playback.value)

    init {
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() { memory.value = readMemory().copy(critical = true) }
            override fun onTrimMemory(level: Int) {
                @Suppress("DEPRECATION")
                if (level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL until ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) onLowMemory()
            }
        })
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(30_000)
                memory.value = readMemory()
            }
        }
    }

    fun playing(active: Boolean) { playback.value = active }
    fun bindImageCache(cache: MemoryCache?) {
        if (cache == null) return
        scope.launch(Dispatchers.Default) {
            state.map { it.imageCacheMb }.distinctUntilChanged().collect { mb -> cache.maxSize = mb * 1_048_576L }
        }
    }

    private fun readMemory(): MemoryBudget {
        val info = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        return MemoryBudget(info.totalMem / 1_048_576L, info.availMem / 1_048_576L, activity.isLowRamDevice,
            info.lowMemory, hardware)
    }
}
