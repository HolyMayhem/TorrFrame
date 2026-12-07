package tv.torrframe.features.updates

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import tv.torrframe.AppGraph
import tv.torrframe.BuildConfig
import tv.torrframe.R
import tv.torrframe.core.localization.uiString
import tv.torrframe.core.network.ServiceFailure

data class UpdateProgress(val bytes: Long, val total: Long, val bytesPerSecond: Long)
data class UpdateLaunch(val intent: Intent, val permission: Boolean = false, val fallback: Boolean = false)
data class UpdatesUi(
    val busy: Boolean = false,
    val message: String = "",
    val serverVersion: String = "",
    val asset: UpdateAsset? = null,
    val downloaded: File? = null,
    val failed: Boolean = false,
    val autoCheck: Boolean = true,
    val autoDownload: Boolean = false,
    val lastCheck: Long = 0,
    val progress: UpdateProgress? = null,
    val installing: Boolean = false,
    val launch: UpdateLaunch? = null,
    val offer: UpdateAsset? = null,
)

class UpdateManager(private val app: Application, private val graph: AppGraph) {
    private val prefs = app.getSharedPreferences("app-updates", Application.MODE_PRIVATE)
    private val mutable = MutableStateFlow(UpdatesUi(
        autoCheck = prefs.getBoolean("autoCheck", true),
        autoDownload = prefs.getBoolean("autoDownload", false),
        lastCheck = prefs.getLong("lastAttempt", 0),
    ))
    val state = mutable.asStateFlow()
    private val directory get() = File(app.cacheDir, "updates")
    private val packageInstaller get() = app.packageManager.packageInstaller
    private var downloadJob: Job? = null
    private var permissionPending = false
    private var started = false

    private val downloadClient by lazy {
        graph.http.client.newBuilder().callTimeout(0, TimeUnit.SECONDS).followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val url = chain.request().url
                if (!url.isHttps || url.port != 443 || url.host !in downloadHosts) {
                    throw IOException("Untrusted update redirect")
                }
                chain.proceed(chain.request())
            }.build()
    }

    private fun text(id: Int, vararg values: Any) = app.uiString(id, *values)

    @Synchronized private fun action(download: Boolean = false, block: suspend () -> Unit): Job? {
        if (state.value.busy || state.value.installing || state.value.launch != null || permissionPending) return null
        mutable.update { it.copy(busy = true, failed = false, message = "") }
        val job = graph.scope.launch(start = CoroutineStart.LAZY) {
            try {
                graph.ready.await()
                block()
            } catch (e: CancellationException) {
                if (download) mutable.update { it.copy(message = text(R.string.update_cancelled)) }
                throw e
            } catch (e: UpdateFailure) {
                fail(e.message.orEmpty())
            } catch (_: Exception) {
                if (download && !currentCoroutineContext().isActive) {
                    mutable.update { it.copy(message = text(R.string.update_cancelled)) }
                } else {
                    fail(text(if (download) R.string.update_download_failed else R.string.update_failed))
                }
            } finally {
                mutable.update { it.copy(busy = false, progress = null) }
            }
        }
        if (download) {
            downloadJob = job
            job.invokeOnCompletion {
                synchronized(this) {
                    if (downloadJob === job) downloadJob = null
                    // A coroutine cancelled before dispatch never enters its finally block.
                    if (job.isCancelled && state.value.progress != null) {
                        mutable.update { it.copy(busy = false, progress = null, message = text(R.string.update_cancelled)) }
                    }
                }
            }
            mutable.update { it.copy(progress = UpdateProgress(0, it.asset?.size ?: 0, 0)) }
        }
        job.start()
        return job
    }

    private fun fail(message: String) {
        mutable.update { it.copy(failed = true, message = message) }
    }

    private fun verify(condition: Boolean, id: Int) {
        if (!condition) throw UpdateFailure(text(id))
    }

    fun server() = action {
        val version = fetchLatestRelease(graph.http, "YouROK/TorrServer").getString("tag_name")
        mutable.update { it.copy(serverVersion = version, message = text(R.string.update_latest_server, version)) }
    }

    fun setPreferences(autoCheck: Boolean, autoDownload: Boolean) {
        prefs.edit().putBoolean("autoCheck", autoCheck).putBoolean("autoDownload", autoDownload).apply()
        mutable.update { it.copy(autoCheck = autoCheck, autoDownload = autoDownload) }
    }

    @Synchronized fun start() {
        if (started) return
        started = true
        graph.scope.launch {
            withContext(Dispatchers.IO) { cleanup() }
            delay(3_000)
            val snapshot = state.value
            if (snapshot.autoCheck && autoCheckDue(System.currentTimeMillis(), snapshot.lastCheck,
                    prefs.getLong("lastSuccess", 0), prefs.getLong("retryAt", 0))) {
                check(automatic = true)?.join()
                if (state.value.autoDownload && state.value.asset != null && !state.value.failed) download()
            }
        }
    }

    fun check(automatic: Boolean = false) = action {
        val now = System.currentTimeMillis()
        prefs.edit().putLong("lastAttempt", now).putLong("retryAt", now + RETRY_INTERVAL).apply()
        mutable.update { it.copy(lastCheck = now) }
        val release = try {
            fetchLatestRelease(graph.http, AppReleases.REPOSITORY)
        } catch (e: ServiceFailure) {
            if (e.status != 404) {
                val retry = (e.retryAfterMillis ?: RETRY_INTERVAL).coerceIn(RETRY_INTERVAL, DAY)
                prefs.edit().putLong("retryAt", now + retry).apply()
                throw UpdateFailure(text(R.string.update_github_failed, e.status))
            }
            null
        }
        val asset = try {
            release?.let { selectUpdate(it, BuildConfig.VERSION_NAME) }
        } catch (e: InvalidRelease) {
            throw UpdateFailure(text(when (e.issue) {
                ReleaseIssue.MissingApk -> R.string.update_missing_apk
                ReleaseIssue.MissingDigest -> R.string.update_missing_digest
                ReleaseIssue.TooLarge -> R.string.update_too_large
                ReleaseIssue.Invalid -> R.string.update_invalid_release
            }))
        }
        prefs.edit().putLong("lastSuccess", now).apply()
        val previous = state.value
        val keepDownload = previous.asset == asset
        if (!keepDownload) withContext(Dispatchers.IO) { previous.downloaded?.delete() }
        val offer = asset?.takeIf {
            automatic && (prefs.getString("deferredVersion", null) != it.version ||
                prefs.getLong("deferredUntil", 0) <= now)
        }
        mutable.update {
            it.copy(asset = asset, downloaded = it.downloaded.takeIf { keepDownload },
                offer = offer ?: it.offer?.takeIf { old -> old == asset },
                message = when {
                    asset != null -> text(R.string.update_available, asset.version, BuildConfig.VERSION_NAME)
                    release == null -> text(R.string.update_no_release)
                    else -> text(R.string.update_current)
                })
        }
    }

    fun dismissOffer() {
        val offer = state.value.offer ?: return
        prefs.edit().putString("deferredVersion", offer.version)
            .putLong("deferredUntil", System.currentTimeMillis() + DAY).apply()
        mutable.update { it.copy(offer = null) }
    }

    fun download(): Job? = action(download = true) {
        val asset = state.value.asset ?: return@action
        if (state.value.downloaded?.isFile == true) return@action
        val file = withContext(Dispatchers.IO) {
            directory.mkdirs()
            val temporary = File(directory, "pending.apk")
            val final = File(directory, "verified.apk")
            verify(directory.usableSpace >= (asset.size.takeIf { it > 0 } ?: MAX_UPDATE_BYTES) + STORAGE_RESERVE,
                R.string.update_no_space)
            try {
                transfer(asset, temporary)
                try { verifyArchive(temporary) }
                catch (_: java.util.zip.ZipException) { throw UpdateFailure(text(R.string.update_invalid_apk)) }
                ensureActive()
                verify(temporary.renameTo(final), R.string.update_save_failed)
                final
            } finally {
                temporary.delete()
            }
        }
        mutable.update { it.copy(downloaded = file, message = text(R.string.update_verified)) }
    }

    @Synchronized fun cancelDownload(): Boolean {
        val job = downloadJob?.takeIf { it.isActive } ?: return false
        job.cancel()
        return true
    }

    private suspend fun transfer(asset: UpdateAsset, destination: File) = coroutineScope {
        val call = downloadClient.newCall(Request.Builder().url(asset.url).build())
        // Keep the request cancellable while doing blocking file and socket I/O off the main thread.
        val cancel = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                verify(response.isSuccessful, R.string.update_download_failed)
                val length = response.body.contentLength()
                verify(length <= MAX_UPDATE_BYTES, R.string.update_too_large)
                verify(asset.size <= 0 || length < 0 || length == asset.size, R.string.update_integrity_failed)
                val total = asset.size.takeIf { it > 0 } ?: length
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                var sampledBytes = 0L
                var sampledAt = SystemClock.elapsedRealtime()
                response.body.byteStream().use { input ->
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            verify(bytes <= MAX_UPDATE_BYTES, R.string.update_too_large)
                            verify(total <= 0 || bytes <= total, R.string.update_integrity_failed)
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            val now = SystemClock.elapsedRealtime()
                            if (now - sampledAt >= 500) {
                                val rate = (bytes - sampledBytes) * 1000 / (now - sampledAt)
                                mutable.update { it.copy(progress = UpdateProgress(bytes, total, rate)) }
                                sampledBytes = bytes
                                sampledAt = now
                            }
                        }
                    }
                }
                verify(total <= 0 || bytes == total, R.string.update_integrity_failed)
                verify(digest.digest().hex() == asset.digest, R.string.update_integrity_failed)
            }
        } finally {
            cancel.cancel()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File): Long {
        val libraries = listOf("libtorrserver.so", "libffmpegJNI.so", "libvlc.so", "libvlcjni.so", "libc++_shared.so")
        ZipFile(file).use { apk ->
            verify(listOf("arm64-v8a", "armeabi-v7a").all { abi ->
                libraries.all { apk.getEntry("lib/$abi/$it")?.size?.let { size -> size > 0 } == true }
            }, R.string.update_missing_apk)
        }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm = app.packageManager
        val installed = pm.getPackageInfo(app.packageName, flags)
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw UpdateFailure(text(R.string.update_invalid_apk))
        verify(archive.packageName == app.packageName, R.string.update_wrong_app)
        val info = archive.applicationInfo ?: throw UpdateFailure(text(R.string.update_invalid_apk))
        verify(info.minSdkVersion <= Build.VERSION.SDK_INT && Build.SUPPORTED_ABIS.any { it in supportedAbis },
            R.string.update_incompatible)
        verify(info.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0, R.string.update_invalid_apk)
        fun signers(info: android.content.pm.PackageInfo) =
            (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
                .orEmpty().map { it.toByteArray().hex() }.toSet()
        val installedSigners = signers(installed)
        verify(installedSigners.isNotEmpty() && installedSigners == signers(archive), R.string.update_wrong_signature)
        val current = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        val newer = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        verify(newer > current, R.string.update_old_apk)
        return newer
    }

    fun install() = action {
        val apk = state.value.downloaded ?: return@action
        if (!app.packageManager.canRequestPackageInstalls()) {
            mutable.update {
                it.copy(message = text(R.string.update_allow_install), launch = UpdateLaunch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null)),
                    permission = true))
            }
            return@action
        }
        withContext(Dispatchers.IO) {
            val version = verifyArchive(apk)
            try {
                commit(apk, version)
            } catch (_: UnsupportedOperationException) {
                fallback(apk, version)
            } catch (_: SecurityException) {
                fallback(apk, version)
            }
        }
    }

    private fun fallback(apk: File, version: Long) {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
        prefs.edit().putLong("targetVersion", version).commit()
        mutable.update { it.copy(installing = true, launch = UpdateLaunch(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), fallback = true)) }
    }

    private fun commit(apk: File, version: Long) {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        val id = packageInstaller.createSession(params)
        try {
            packageInstaller.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val callback = Intent(app, UpdateInstallReceiver::class.java).setAction(INSTALL_RESULT)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(app, id, callback, flags)
                check(prefs.edit().putInt("sessionId", id).putLong("targetVersion", version).commit())
                mutable.update { it.copy(installing = true, message = text(R.string.update_installing)) }
                try { session.commit(pending.intentSender) }
                catch (e: Exception) { pending.cancel(); throw e }
            }
        } catch (e: Exception) {
            runCatching { packageInstaller.abandonSession(id) }
            prefs.edit().remove("sessionId").remove("targetVersion").apply()
            mutable.update { it.copy(installing = false) }
            throw e
        }
    }

    @Synchronized fun takeLaunch(): UpdateLaunch? {
        val launch = state.value.launch ?: return null
        if (state.value.busy) return null
        permissionPending = launch.permission
        mutable.update { it.copy(launch = null) }
        return launch
    }

    @Synchronized fun permissionResult() {
        permissionPending = false
        if (app.packageManager.canRequestPackageInstalls()) install()
        else fail(text(R.string.update_allow_install))
    }

    fun fallbackReturned() {
        mutable.update { it.copy(installing = false, message = text(R.string.update_fallback_returned)) }
    }

    @Synchronized fun installerFailed() {
        permissionPending = false
        val id = prefs.getInt("sessionId", -1)
        if (id >= 0) graph.scope.launch(Dispatchers.IO) { runCatching { packageInstaller.abandonSession(id) } }
        mutable.update { it.copy(installing = false, failed = true, message = text(R.string.update_installer_missing)) }
    }

    @Suppress("DEPRECATION")
    internal fun installResult(intent: Intent) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id < 0 || id != prefs.getInt("sessionId", -1)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirmation != null) {
                mutable.update { it.copy(installing = true, launch = UpdateLaunch(confirmation),
                    message = text(R.string.update_confirm_on_device)) }
                return
            }
            installerFailed()
            return
        }
        prefs.edit().remove("sessionId").apply()
        if (status == PackageInstaller.STATUS_SUCCESS) {
            mutable.update { it.copy(launch = null, message = text(R.string.update_installed)) }
            graph.scope.launch(Dispatchers.IO) { cleanup() }
        } else {
            prefs.edit().remove("targetVersion").apply()
            mutable.update { it.copy(installing = false, launch = null, failed = true, message = text(
                if (status == PackageInstaller.STATUS_FAILURE_ABORTED) R.string.update_install_cancelled else R.string.update_install_failed)) }
        }
    }

    internal fun packageReplaced(onComplete: () -> Unit) {
        graph.scope.launch(Dispatchers.IO) { cleanup() }.invokeOnCompletion { onComplete() }
    }

    @Synchronized private fun cleanup() {
        if (state.value.busy) return
        val target = prefs.getLong("targetVersion", 0)
        if (target in 1..BuildConfig.VERSION_CODE.toLong()) {
            directory.deleteRecursively()
            prefs.edit().remove("targetVersion").remove("sessionId").apply()
            mutable.update { it.copy(downloaded = null, installing = false, launch = null, message = text(R.string.update_installed)) }
        } else {
            val id = prefs.getInt("sessionId", -1)
            // Startup after process death. The confirmation Intent cannot survive process death.
            if (id >= 0 && !state.value.installing) {
                runCatching { packageInstaller.abandonSession(id) }
                prefs.edit().remove("sessionId").remove("targetVersion").apply()
            }
            File(directory, "pending.apk").delete()
            File(directory, "verified.apk").takeIf { it != state.value.downloaded }?.delete()
        }
    }

    private class UpdateFailure(message: String) : IOException(message)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

    companion object {
        internal const val INSTALL_RESULT = "tv.torrframe.UPDATE_INSTALL_RESULT"
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val RETRY_INTERVAL = 30 * 60 * 1000L
        private const val STORAGE_RESERVE = 32L * 1024 * 1024
        private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
        private val supportedAbis = setOf("arm64-v8a", "armeabi-v7a")
    }
}
