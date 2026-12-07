package tv.torrframe

import tv.torrframe.core.telemetry.TelemetryFeature
import tv.torrframe.core.localization.uiString
import android.app.Application
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import tv.torrframe.core.network.Http
import tv.torrframe.core.storage.SettingsStore
import tv.torrframe.core.database.LibraryStore
import tv.torrframe.core.server.*
import tv.torrframe.features.search.JackettClient
import tv.torrframe.features.metadata.*
import tv.torrframe.features.library.LibraryRepository
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.disk.DiskCache
import coil3.network.NetworkFetcher
import okio.Path.Companion.toOkioPath
import androidx.core.content.edit
import android.app.Activity
import android.os.Bundle

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
class AppGraph(val app: Application) {
    val startupSplash = tv.torrframe.features.startup.StartupSplashState(android.os.SystemClock::elapsedRealtime)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val ready = CompletableDeferred<Unit>()
    val setup = tv.torrframe.onboarding.SetupController(app.getSharedPreferences("first-run-setup", Application.MODE_PRIVATE), scope)
    private val developerPreferences = app.getSharedPreferences("developer-access", Application.MODE_PRIVATE)
    private val developerAccessLock = kotlinx.coroutines.sync.Mutex()
    val developer = tv.torrframe.features.developer.DeveloperControls(developerPreferences.getBoolean("unlocked", BuildConfig.DEBUG))
    val networkDiagnostics = tv.torrframe.core.network.NetworkDiagnostics()
    val settings = SettingsStore(app)
    internal val performance = tv.torrframe.core.performance.PerformanceManager(app, settings, scope)
    val telemetry = tv.torrframe.core.telemetry.TelemetryController(app, scope) {
        settings.state.value.let {
            tv.torrframe.core.telemetry.TelemetryAppearance(it.uiLanguage, it.uiTheme, it.uiAccent, it.uiScalePercent)
        }
    }
    val uiSounds = tv.torrframe.ui.sound.UiSounds(app) { ready.isCompleted && !ready.isCancelled && settings.state.value.uiSoundsEnabled }
    val http = Http(beforeRequest = developer::beforeRequest, diagnostics = networkDiagnostics,
        dnsOverride = tv.torrframe.core.network.TmdbDns(),
        catalogRouting = tv.torrframe.core.network.CatalogRouteInterceptor(settings = { settings.state.value.catalogNetwork }))
    private val imagePreferences = app.getSharedPreferences("image-routing", Application.MODE_PRIVATE)
    val imageNetwork = tv.torrframe.core.network.CatalogImageNetwork(http.client,
        { settings.state.value.catalogNetwork }, tv.torrframe.core.network.CatalogImageRoutes(
            imagePreferences.getString("preferredHost", "").orEmpty(),
            { imagePreferences.edit { putString("preferredHost", it) } }), networkDiagnostics)
    val serverWebAddress = ServerWebAddressMonitor(app, settings, scope)
    val store = LibraryStore(app)
    val api = TorrServerApi(http, onInteraction = { endpoint ->
        val current = settings.state.value
        val builtin = current.useLocalServer && endpoint == current.torrServerUrl
        telemetry.record(if (builtin) TelemetryFeature.BuiltinTorrServer else TelemetryFeature.ExternalTorrServer)
    }) { settings.state.value.torrServerUrl }
    // Keep process health checks real even while user-facing API failures are simulated.
    private val localApi = TorrServerApi(Http(http.client)) { "http://127.0.0.1:${settings.state.value.port}" }
    val connection = ServerConnection(api, settings.state, scope) { performance.current().background.pollMs }
    val server = ServerController(app, localApi, scope, settings, performance::current)
    val jackett = JackettClient(http) { telemetry.record(TelemetryFeature.Jackett) }
    val torrentSearchNetwork = tv.torrframe.features.torrentsearch.data.TorrentSearchNetwork(http)
    private val builtinSources = tv.torrserve.torrentsearch.provider.builtinProviders(torrentSearchNetwork)
    internal val externalSources = tv.torrframe.core.storage.ExternalSearchSource.entries.map { source ->
        tv.torrframe.features.torrentsearch.data.ExternalSearchProvider(source, { settings.state.value },
            torrentSearchNetwork, jackett, server::requireRunning)
    }
    val jackettSearch = tv.torrserve.torrentsearch.engine.TorrentSearchEngine(externalSources.filter { it.id == "jackett" })
    val torrentSearch = tv.torrserve.torrentsearch.engine.TorrentSearchEngine(builtinSources)
    val unifiedSearch = tv.torrserve.torrentsearch.engine.TorrentSearchEngine(builtinSources + externalSources)
    val tmdb = tv.torrframe.core.network.TmdbClient(http)
    val catalogCache = tv.torrframe.features.catalog.data.SqliteCatalogCache(app)
    val catalogUserLists = tv.torrframe.features.catalog.data.SqliteCatalogUserLists(app, onToggle = { list ->
        telemetry.record(if (list == tv.torrframe.features.catalog.domain.CatalogUserList.Favorites)
            TelemetryFeature.Favorites else TelemetryFeature.WatchLater)
    })
    val catalog = tv.torrframe.features.catalog.data.ConfiguredCatalogRepository(
        { settings.state.value.catalogNetwork }, http, tmdb,
        tv.torrframe.features.developer.DeveloperCatalogCache(catalogCache, developer), scope) { origin ->
        when (origin) {
            tv.torrframe.features.catalog.domain.CatalogOrigin.Tmdb -> telemetry.record(TelemetryFeature.Tmdb)
            tv.torrframe.features.catalog.domain.CatalogOrigin.Cub -> telemetry.record(TelemetryFeature.Cub)
            else -> Unit
        }
    }
    val metadataProviders = MetadataProviders(http, tmdb)
    val metadata = MetadataResolver(metadataProviders, store) { developer.state.value.bypassMetadata(it) }
    val phonePreferences = tv.torrframe.phoneRemote.settings.PhoneRemotePreferences(app)
    private val serverOperations = kotlinx.coroutines.sync.Mutex()
    val serverActions = TorrServerActions(app, settings, server, api, connection, scope, serverOperations) { phonePreferences.state.value.takeIf { it.enabled }?.port }
    val updates = tv.torrframe.features.updates.UpdateManager(app, this)
    val metadataEditor = MetadataEditor(store, metadataProviders, settings)
    val externalPlayers = tv.torrframe.features.player.ExternalPlayers(app)
    val playback = tv.torrframe.features.player.PlaybackCoordinator(app, { settings.state.value }) {
        server.foreground && !isExiting
    }
    val library = LibraryRepository(store, api, server, jackett, metadata, settings, scope, serverOperations)
    val phoneRemote by lazy { tv.torrframe.phoneRemote.server.PhoneRemoteManager(this) }
    @Volatile internal var isExiting = false
        private set
    private var exitInProgress = false

    internal suspend fun closeSession(): Boolean {
        if (exitInProgress) return false
        exitInProgress = true
        isExiting = true
        server.beginExit()
        telemetry.foreground(false)
        uiSounds.foreground(false)
        connection.foreground(false)
        var success = true
        suspend fun stop(operation: suspend () -> Unit) {
            try { operation() }
            catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                android.util.Log.w("TorrFrameExit", "Shutdown step failed: ${e.javaClass.simpleName}")
                success = false
            }
        }
        try {
            stop { phoneRemote.stopForExit() }
            stop { playback.stopForExit() }
            stop { LocalServerService.stop(app) }
            stop { server.stopForExit() }
            http.client.dispatcher.cancelAll()
            return success
        } finally { exitInProgress = false }
    }

    @android.annotation.SuppressLint("UseKtx") // Must check commit result before exposing the persistent menu.
    suspend fun toggleDeveloper(): Boolean? = developerAccessLock.withLock {
        val enabled = !developer.enabled
        val saved = withContext(Dispatchers.IO) { developerPreferences.edit().putBoolean("unlocked", enabled).commit() }
        if (!saved) return@withLock null
        developer.setEnabled(enabled)
        enabled
    }
    init {
        scope.launch {
            developer.state.map { it.serverUnavailable }.distinctUntilChanged().drop(1).collectLatest {
                ready.await(); connection.check()
            }
        }
        scope.launch {
            try {
                setup.initialize(settings.hasStoredSettings())
                settings.load(); ready.complete(Unit)
                launch { telemetry.initialize() }
                launch { settings.state.map { it.uiSoundsEnabled }.distinctUntilChanged().collect { uiSounds.settingsChanged() } }
                if (settings.state.value.startOnBoot && settings.state.value.needsLocalService) {
                    try { LocalServerService.start(app) }
                    catch (_: RuntimeException) { server.backgroundError(app.uiString(tv.torrframe.R.string.boot_restricted)) }
                }
            }
            catch (e: Exception) {
                if (e is CancellationException) throw e
                server.backgroundError(app.uiString(tv.torrframe.R.string.settings_load_failed))
                ready.completeExceptionally(IllegalStateException("Could not load encrypted settings."))
            }
        }
        scope.launch {
            try { ready.await() }
            catch (e: Exception) { if (e is CancellationException) throw e; return@launch }
            server.state.collect { state ->
                if (state is ServerState.Running) connection.check()
            }
        }
        scope.launch {
            combine(playback.state, server.externalPlayback) { internal, external -> internal.active || external }
                .distinctUntilChanged().collect(performance::playing)
        }
        SingletonImageLoader.setSafe { context -> ImageLoader.Builder(context)
            .components { add(NetworkFetcher.Factory(networkClient = { imageNetwork })) }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(performance.current().imageCacheMb * 1_048_576L).build() }
            .diskCache { DiskCache.Builder().directory(app.cacheDir.resolve("images").toOkioPath()).maxSizeBytes(128L * 1024 * 1024).build() }
            .build().also { performance.bindImageCache(it.memoryCache) } }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var visible = 0
            override fun onActivityStarted(activity: Activity) {
                visible++
                scope.launch {
                    runCatching {
                        ready.await()
                        if (visible > 0 && !isExiting) {
                            telemetry.foreground(true)
                            uiSounds.foreground(true)
                            server.foreground(true)
                            if (settings.state.value.needsLocalService) {
                                try { LocalServerService.start(app) }
                                catch (_: RuntimeException) { server.backgroundError(app.uiString(R.string.boot_restricted)) }
                            }
                            connection.foreground(true)
                            phoneRemote.initialize()
                            runCatching { library.sync() }
                        }
                    }
                }
            }
            override fun onActivityStopped(activity: Activity) { visible--; if(visible == 0) { telemetry.foreground(false); uiSounds.foreground(false); server.foreground(false); connection.foreground(false) } }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                if (activity is MainActivity && isExiting && !exitInProgress) {
                    server.resumeAfterExit()
                    isExiting = false
                }
            }
            override fun onActivityDestroyed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        })
    }
}

class TorrFrameApplication : Application() {
    lateinit var graph: AppGraph
    override fun onCreate() { super.onCreate(); graph = AppGraph(this) }
}
