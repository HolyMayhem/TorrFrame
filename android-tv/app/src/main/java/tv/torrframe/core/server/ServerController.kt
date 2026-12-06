package tv.torrframe.core.server

import tv.torrframe.core.localization.uiString
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import tv.torrframe.R
import tv.torrframe.core.performance.Diagnostics
import tv.torrframe.core.storage.Settings
import tv.torrframe.core.storage.SettingsStore

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data object Stopping : ServerState
    data class Running(val version: String, val pid: Long) : ServerState
    data class Error(val message: String) : ServerState
}
class ServerController(private val context: Context, private val api: TorrServerApi,
    private val scope: CoroutineScope, private val settings: SettingsStore,
    private val performance: () -> tv.torrframe.core.performance.PerformancePolicy) {
    private val executable = File(context.applicationInfo.nativeLibraryDir, "libtorrserver.so")
    private val directory = File(context.filesDir, "torrserver").apply { mkdirs() }
    private val marker = File(directory, "managed.pid")
    private val events = File(directory, "server-events.log")
    private val lock = Mutex()
    private var supervisor: Job? = null
    private var idleJob: Job? = null
    private val waiters = AtomicInteger()

    @Volatile private var closedForExit = false

    @Volatile var foreground = false
        private set
    @Volatile var playbackOwned = false
    @Volatile var backgroundOwned = false
    private val mutableExternalPlayback = MutableStateFlow(false)
    val externalPlayback = mutableExternalPlayback.asStateFlow()
    val hasPlayback get() = playbackOwned || externalPlayback.value
    private val needed get() = foreground || hasPlayback || backgroundOwned || waiters.get() > 0

    private val mutable = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state = mutable.asStateFlow()
    private val mutableConnectionGeneration = MutableStateFlow(0L)
    val connectionGeneration = mutableConnectionGeneration.asStateFlow()
    private val backgroundFailure = MutableStateFlow("")
    val backgroundError = backgroundFailure.asStateFlow()

    fun externalPlayback(active: Boolean) {
        mutableExternalPlayback.value = active
        scheduleIdleStop()
    }

    fun foreground(visible: Boolean) {
        foreground = visible
        if (visible && !closedForExit) scope.launch { start(manual = false) }
        scheduleIdleStop()
    }

    @Synchronized fun scheduleIdleStop() {
        idleJob?.cancel()
        if (!needed && !closedForExit) idleJob = scope.launch(Dispatchers.IO) {
            delay(15_000)
            lock.withLock { if (!needed) stopManagedProcess() }
        }
    }

    suspend fun start(manual: Boolean = true) {
        waiters.incrementAndGet()
        try {
            val await = lock.withLock {
                val config = settings.state.value
                if (closedForExit || !config.useLocalServer || (config.localServerPaused && !manual)) return@withLock false
                if (manual && config.localServerPaused) settings.update { it.copy(localServerPaused = false) }
                if (mutable.value is ServerState.Running) return@withLock false
                if (mutable.value is ServerState.Error && !manual) return@withLock false
                if (mutable.value is ServerState.Error || mutable.value == ServerState.Stopped) supervisor?.join()
                if (supervisor?.isActive != true) {
                    mutable.value = ServerState.Starting
                    supervisor = scope.launch(Dispatchers.IO) { supervise() }
                }
                true
            }
            if (await) state.first { it is ServerState.Running || it is ServerState.Error || it == ServerState.Stopped }
        } finally {
            waiters.decrementAndGet()
            scheduleIdleStop()
        }
    }

    private enum class Failure(val message: Int) {
        Start(R.string.server_start_failed), Timeout(R.string.server_start_failed),
        Exited(R.string.server_exited), Unhealthy(R.string.server_unavailable)
    }

    private suspend fun supervise() {
        val recovery = ServerRecovery()
        while (currentCoroutineContext().isActive) {
            val config = settings.state.value
            if (closedForExit || !config.useLocalServer || config.localServerPaused || !needed) {
                mutable.value = ServerState.Stopped
                return
            }
            val failure = runChild(config, recovery)
            val delayMs = recovery.retryDelay()
            record("${failure.name} retry_ms=${delayMs ?: 0}")
            if (delayMs == null) {
                mutable.value = ServerState.Error(context.uiString(failure.message))
                return
            }
            mutable.value = ServerState.Starting
            delay(delayMs)
        }
    }

    private suspend fun runChild(config: Settings, recovery: ServerRecovery): Failure {
        val began = Diagnostics.mark()
        val policy = performance()
        val localApi = api.at(ServerAddress.local(config.port))
        var child: Process? = null
        return try {
            check(executable.isFile && executable.canExecute())
            recoverOrphan()
            marker.delete()
            ServerSocket().use { it.bind(InetSocketAddress(config.serverBindAddress, config.port)) }
            // The PID survives exec, and all values are supplied as positional arguments.
            val managed = ProcessBuilder("/system/bin/sh", "-c",
                "echo \$\$ > \"\$1\"; exec \"\$2\" --path \"\$3\" --port \"\$4\" --ip \"\$5\"",
                "torrframe", marker.absolutePath, executable.absolutePath, directory.absolutePath,
                config.port.toString(), config.serverBindAddress)
                .directory(directory).redirectErrorStream(true).redirectOutput(File("/dev/null"))
                .apply { environment()["GOMEMLIMIT"] = "${policy.goMemoryMb}MiB"; environment()["GOGC"] = policy.goGc.toString() }
                .start()
            child = managed
            val running = withTimeoutOrNull(30_000) startup@{
                val pid = withTimeoutOrNull(3_000) {
                    var value: Long? = null
                    while (value == null && managed.isAlive) {
                        value = marker.takeIf(File::isFile)?.readText()?.trim()?.toLongOrNull()
                        if (value == null) delay(20)
                    }
                    value
                } ?: return@startup null
                var version: String? = null
                while (version == null && managed.isAlive) {
                    version = probe(localApi)
                    if (version == null) delay(250)
                }
                if (version == null) return@startup null
                if (!config.engineSettingsInitialized) {
                    localApi.configureCache(policy.torrentCacheMb)
                    settings.update { it.copy(engineSettingsInitialized = true) }
                } else {
                    localApi.applyCacheBudget(policy.torrentCacheMb)
                }
                ServerState.Running(version, pid)
            } ?: return if (managed.isAlive) Failure.Timeout else Failure.Exited
            mutable.value = running
            Diagnostics.elapsed("server_start", began)
            var nextProbe = SystemClock.elapsedRealtime() + PROBE_MS
            while (currentCoroutineContext().isActive) {
                if (runInterruptible { managed.waitFor(1, TimeUnit.SECONDS) }) return Failure.Exited
                if (SystemClock.elapsedRealtime() >= nextProbe) {
                    val healthy = probe(localApi) != null
                    val now = SystemClock.elapsedRealtime()
                    if (!recovery.health(healthy, now)) return Failure.Unhealthy
                    nextProbe = now + PROBE_MS
                }
            }
            Failure.Exited
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Failure.Start
        } finally {
            withContext(NonCancellable) {
                if (child?.let(::terminate) == true) marker.delete()
            }
        }
    }

    private suspend fun probe(target: TorrServerApi): String? = withTimeoutOrNull(2_500) {
        try { target.version().takeIf { it.startsWith("MatriX") || it.startsWith("TorrServer") } }
        catch (e: Exception) { if (e is CancellationException) throw e else null }
    }

    private fun terminate(child: Process): Boolean {
        if (!child.isAlive) return true
        child.destroy()
        if (child.waitFor(3, TimeUnit.SECONDS)) return true
        child.destroyForcibly()
        return child.waitFor(3, TimeUnit.SECONDS)
    }

    private fun ownedCommand(pid: Int): List<String>? = runCatching {
        if (Os.stat("/proc/$pid").st_uid != Os.getuid()) return null
        File("/proc/$pid/cmdline").readBytes().toString(Charsets.UTF_8).split('\u0000')
            .takeIf { it.firstOrNull() == executable.absolutePath && directory.absolutePath in it }
    }.getOrNull()

    private suspend fun recoverOrphan() {
        val pid = marker.takeIf(File::isFile)?.readText()?.trim()?.toIntOrNull()?.takeIf { it > 1 } ?: return
        val command = ownedCommand(pid) ?: return
        for (signal in listOf(OsConstants.SIGTERM, OsConstants.SIGKILL)) {
            if (ownedCommand(pid) != command) return
            runCatching { Os.kill(pid, signal) }
            repeat(20) {
                if (ownedCommand(pid) != command) return
                delay(50)
            }
        }
        check(ownedCommand(pid) != command)
    }

    private fun record(event: String) {
        Log.i("TorrFrameServer", event)
        runCatching {
            if (events.length() >= 4_096L) events.writeText("")
            events.appendText("${System.currentTimeMillis()} $event\n")
        }
    }

    private suspend fun stopManagedProcess() {
        mutable.value = ServerState.Stopping
        supervisor?.cancelAndJoin()
        supervisor = null
        try {
            recoverOrphan()
            marker.delete()
            mutable.value = ServerState.Stopped
        } catch (e: Exception) {
            mutable.value = ServerState.Error(context.uiString(R.string.server_unavailable))
            throw e
        }
    }

    internal fun beginExit() {
        closedForExit = true
        foreground = false
        idleJob?.cancel()
    }

    internal fun resumeAfterExit() { closedForExit = false }

    internal suspend fun stopForExit() = withContext(Dispatchers.IO) {
        lock.withLock {
            backgroundOwned = false
            mutableExternalPlayback.value = false
            mutableConnectionGeneration.value++
            stopManagedProcess()
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        lock.withLock {
            ensureIdle()
            settings.update { it.copy(localServerPaused = true) }
            stopManagedProcess()
            record("StoppedByUser")
        }
    }

    suspend fun changeConnection(save: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            ensureIdle()
            mutableConnectionGeneration.value++
            stopManagedProcess()
            save()
        }
    }

    private fun ensureIdle() {
        check(!hasPlayback) { context.uiString(R.string.server_stop_playback) }
    }

    fun backgroundError(message: String) { backgroundFailure.value = message }
    suspend fun restart() {
        withContext(Dispatchers.IO) { lock.withLock { ensureIdle(); stopManagedProcess() } }
        start(manual = true)
    }

    suspend fun requireRunning() {
        check(!closedForExit) { context.uiString(R.string.exit_app_title) }
        val config = settings.state.value
        if (!config.useLocalServer) {
            withTimeout(12_000) { api.at(config.torrServerUrl).version() }
        } else {
            start(manual = false)
            check(state.value is ServerState.Running) { context.uiString(R.string.server_unavailable) }
        }
    }

    private companion object {
        const val PROBE_MS = 8_000L
    }
}
