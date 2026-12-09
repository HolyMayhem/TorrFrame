package tv.torrframe.features.updates

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import okhttp3.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import tv.torrframe.AppGraph
import tv.torrframe.BuildConfig
import tv.torrframe.core.telemetry.fromStoredChoice
import tv.torrframe.R
import tv.torrframe.core.localization.uiString
import tv.torrframe.core.network.ServiceFailure

data class UpdateProgress(val bytes: Long, val total: Long, val bytesPerSecond: Long)
data class UpdateLaunch(val intent: Intent, val permission: Boolean = false, val fallback: Boolean = false)
data class UpdatesUi(
    val busy: Boolean = false,
    val message: String = "",
    val asset: UpdateAsset? = null,
    val downloaded: File? = null,
    val failed: Boolean = false,
    val autoCheck: Boolean = true,
    val lastCheck: Long = 0,
    val progress: UpdateProgress? = null,
    val installing: Boolean = false,
    val launch: UpdateLaunch? = null,
    val offer: UpdateAsset? = null,
    val installedNotice: ReleaseNotes? = null,
)

class UpdateManager(private val app: Application, private val graph: AppGraph) {
    private val prefs = app.getSharedPreferences("app-updates", Application.MODE_PRIVATE)
    private val mutable = MutableStateFlow(UpdatesUi(
        autoCheck = prefs.getBoolean("autoCheck", true),
        lastCheck = prefs.getLong("lastAttempt", 0),
    ))
    val state = mutable.asStateFlow()
    private val directory get() = File(app.filesDir, "updates")
    private val packageInstaller get() = app.packageManager.packageInstaller
    private var downloadJob: Job? = null
    private var permissionPending = false
    private val foregroundChecks = Mutex()
    private val recheck = MutableStateFlow(0)
    private val restored = graph.scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { restore() }

    private val downloadClient by lazy {
        graph.http.client.newBuilder().callTimeout(0, TimeUnit.SECONDS).followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val url = chain.request().url
                val fixture = BuildConfig.UPDATE_FIXTURE && url.scheme == "http" && url.host == "127.0.0.1" && url.port == 8769
                if (!fixture && (!url.isHttps || url.port != 443 || url.host !in downloadHosts)) {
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
                restored.await()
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

    private fun recordUpdate(counter: tv.torrframe.core.telemetry.TelemetryCounter) {
        graph.telemetry.record(setOf(tv.torrframe.core.telemetry.TelemetryFeature.AppUpdates), setOf(counter))
    }

    @Synchronized fun setAutoCheck(enabled: Boolean) {
        prefs.edit().putBoolean("autoCheck", enabled).apply()
        mutable.update { current ->
            current.copy(autoCheck = enabled,
                offer = if (enabled) offerFor(current.asset, System.currentTimeMillis()) else null)
        }
        recheck.update { it + 1 }
    }

    suspend fun watchForeground() = foregroundChecks.withLock {
        restored.await()
        delay(3_000)
        if (prefs.getBoolean("reportUpgrade", false)) {
            prefs.edit().remove("reportUpgrade").apply()
            recordUpdate(tv.torrframe.core.telemetry.TelemetryCounter.UpdatesSucceeded)
        }
        coroutineScope {
            launch { prepareInstalledNotice() }
            while (isActive) {
                val revision = recheck.value
                val snapshot = state.value
                if (!snapshot.autoCheck) {
                    recheck.first { it != revision }
                    continue
                }
                val now = System.currentTimeMillis()
                val lastCheck = snapshot.lastCheck.takeIf {
                    prefs.getInt("checkedVersion", 0) == BuildConfig.VERSION_CODE
                } ?: 0
                val next = nextUpdateCheck(now, lastCheck, prefs.getLong("lastSuccess", 0), prefs.getLong("retryAt", 0))
                if (next > now) withTimeoutOrNull(next - now) { recheck.first { it != revision } }
                else check(automatic = true)?.join() ?: delay(2_500)
            }
        }
    }

    private suspend fun prepareInstalledNotice() {
        val version = BuildConfig.VERSION_NAME
        if (state.value.installedNotice != null || prefs.getString("seenWhatsNew", null) == version) return
        val notes = savedRelease("installedRelease")?.notesFor(version)
            ?: if (hasBundledReleaseNotes(version)) {
                ReleaseNotes("", "")
            } else {
                withTimeoutOrNull(5_000) {
                    try {
                        fetchInstalledNotes(graph.http, version, BuildConfig.UPDATE_FIXTURE)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        mutable.update { it.copy(installedNotice = notes ?: ReleaseNotes("", "")) }
    }

    fun dismissInstalledNotice() {
        prefs.edit().putString("seenWhatsNew", BuildConfig.VERSION_NAME).remove("installedRelease").apply()
        mutable.update { it.copy(installedNotice = null) }
    }

    private fun savedRelease(key: String) = prefs.getString(key, null)?.let { json ->
        runCatching { JSONObject(json) }.getOrNull()
    }

    private fun offerFor(asset: UpdateAsset?, now: Long) = asset?.takeIf {
        prefs.getString("deferredVersion", null) != it.version || prefs.getLong("deferredUntil", 0) <= now
    }

    private fun restore() {
        cleanup()
        val saved = savedRelease("release")
        val asset = saved?.let {
            runCatching { selectUpdate(it, BuildConfig.VERSION_NAME, BuildConfig.UPDATE_FIXTURE) }.getOrNull()
        }
        val file = File(directory, "verified.apk")
        val verified = asset != null && file.isFile && runCatching { verifyDownloaded(file, asset) }.isSuccess
        if (!verified) file.delete()
        if (asset == null) {
            val edit = prefs.edit().remove("release")
            if (prefs.getString("seenWhatsNew", null) != BuildConfig.VERSION_NAME &&
                saved?.notesFor(BuildConfig.VERSION_NAME) != null) edit.putString("installedRelease", saved.toString())
            edit.apply()
        }
        mutable.update { it.copy(asset = asset, offer = if (it.autoCheck) offerFor(asset, System.currentTimeMillis()) else null,
            downloaded = file.takeIf { verified }) }
    }

    @Synchronized fun check(automatic: Boolean = false): Job? {
        if (automatic && !state.value.autoCheck) return null
        return action { checkRelease(automatic) }
    }

    private suspend fun checkRelease(automatic: Boolean) {
        val now = System.currentTimeMillis()
        prefs.edit().putInt("checkedVersion", BuildConfig.VERSION_CODE)
            .putLong("lastAttempt", now).putLong("retryAt", now + RETRY_INTERVAL).apply()
        mutable.update { it.copy(lastCheck = now) }
        val release = try {
            fetchLatestRelease(graph.http, BuildConfig.UPDATE_FIXTURE)
        } catch (e: ServiceFailure) {
            if (e.status != 404) {
                val retry = (e.retryAfterMillis ?: RETRY_INTERVAL).coerceIn(RETRY_INTERVAL, DAY)
                prefs.edit().putLong("retryAt", now + retry).apply()
                throw UpdateFailure(text(R.string.update_github_failed, e.status))
            }
            null
        }
        val asset = try {
            release?.let { selectUpdate(it, BuildConfig.VERSION_NAME, BuildConfig.UPDATE_FIXTURE) }
        } catch (e: InvalidRelease) {
            throw UpdateFailure(text(when (e.issue) {
                ReleaseIssue.MissingApk -> R.string.update_missing_apk
                ReleaseIssue.MissingDigest -> R.string.update_missing_digest
                ReleaseIssue.TooLarge -> R.string.update_too_large
                ReleaseIssue.Invalid -> R.string.update_invalid_release
            }))
        }
        withContext(Dispatchers.IO) {
            val saved = prefs.edit().putLong("lastSuccess", now)
            if (asset == null) saved.remove("release") else saved.putString("release", asset.savedRelease())
            check(saved.commit()) { "Could not save update state" }
        }
        val previous = state.value
        val keepDownload = asset?.sameArchive(previous.asset) == true
        if (!keepDownload) withContext(Dispatchers.IO) { previous.downloaded?.delete() }
        val offer = if (automatic) offerFor(asset, now) else null
        recheck.update { it + 1 }
        mutable.update {
            it.copy(asset = asset, downloaded = it.downloaded.takeIf { keepDownload },
                offer = if (it.autoCheck) offer ?: it.offer?.takeIf { old -> old == asset } else null,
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

    fun download(): Job? = action(download = true) { downloadSelected() }

    private suspend fun downloadSelected(): File? {
        val asset = state.value.asset ?: return null
        state.value.downloaded?.takeIf(File::isFile)?.let { return it }
        val file = withContext(Dispatchers.IO) {
            directory.mkdirs()
            val temporary = File(directory, "pending.apk")
            val final = File(directory, "verified.apk")
            verify(directory.usableSpace >= (asset.size.takeIf { it > 0 } ?: MAX_UPDATE_BYTES) + STORAGE_RESERVE,
                R.string.update_no_space)
            try {
                try {
                    transferUpdate(downloadClient, asset, temporary, android.os.SystemClock::elapsedRealtime) { progress ->
                        mutable.update { it.copy(progress = progress) }
                    }
                } catch (e: UpdateDownloadFailure) {
                    throw UpdateFailure(text(when (e.reason) {
                        DownloadFailure.TooLarge -> R.string.update_too_large
                        DownloadFailure.Integrity -> R.string.update_integrity_failed
                        DownloadFailure.Network -> R.string.update_download_failed
                    }))
                }
                verifyArchive(temporary, asset.version)
                ensureActive()
                verify(temporary.renameTo(final), R.string.update_save_failed)
                final
            } finally {
                temporary.delete()
            }
        }
        mutable.update { it.copy(downloaded = file, message = text(R.string.update_verified)) }
        return file
    }

    private fun verifyDownloaded(file: File, asset: UpdateAsset): Long {
        verify(file.isFile && file.length() in 1..MAX_UPDATE_BYTES &&
            (asset.size <= 0 || file.length() == asset.size), R.string.update_integrity_failed)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        verify(digest.digest().hex() == asset.digest, R.string.update_integrity_failed)
        return verifyArchive(file, asset.version)
    }

    @Synchronized fun cancelDownload(): Boolean {
        val job = downloadJob?.takeIf { it.isActive } ?: return false
        job.cancel()
        return true
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File, releaseVersion: String): Long {
        try {
            verify(hasUpdateLibraries(file), R.string.update_missing_apk)
        } catch (_: java.util.zip.ZipException) {
            throw UpdateFailure(text(R.string.update_invalid_apk))
        }
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm = app.packageManager
        val installed = pm.getPackageInfo(app.packageName, flags)
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw UpdateFailure(text(R.string.update_invalid_apk))
        val info = archive.applicationInfo ?: throw UpdateFailure(text(R.string.update_invalid_apk))
        fun signers(info: android.content.pm.PackageInfo) =
            (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
                .orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
        fun code(info: android.content.pm.PackageInfo) =
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val issue = checkUpdateApk(
            UpdateApk(archive.packageName, archive.versionName.orEmpty(), code(archive), signers(archive),
                info.minSdkVersion, info.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0),
            app.packageName, releaseVersion, code(installed), signers(installed),
            Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toSet(),
        )
        if (issue != null) throw UpdateFailure(text(when (issue) {
            ApkIssue.Package -> R.string.update_wrong_app
            ApkIssue.Signature -> R.string.update_wrong_signature
            ApkIssue.OldVersion -> R.string.update_old_apk
            ApkIssue.Incompatible -> R.string.update_incompatible
            ApkIssue.Invalid -> R.string.update_invalid_apk
        }))
        return code(archive)
    }

    fun install() = action(download = state.value.downloaded == null) {
        val asset = state.value.asset ?: return@action
        graph.telemetry.record(tv.torrframe.core.telemetry.TelemetryFeature.AppUpdates)
        val apk = downloadSelected() ?: return@action
        currentCoroutineContext().ensureActive()
        if (!app.packageManager.canRequestPackageInstalls()) {
            mutable.update {
                it.copy(message = text(R.string.update_allow_install), launch = UpdateLaunch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", app.packageName, null)),
                    permission = true))
            }
            return@action
        }
        withContext(Dispatchers.IO) {
            val version = try { verifyDownloaded(apk, asset) } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                apk.delete()
                mutable.update { it.copy(downloaded = null) }
                throw failure
            }
            verify(directory.usableSpace >= apk.length() + STORAGE_RESERVE, R.string.update_no_space)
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
        if (Build.VERSION.SDK_INT >= 31) {
            val canRequest = app.checkSelfPermission("android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION") ==
                PackageManager.PERMISSION_GRANTED
            params.setRequireUserAction(if (canRequest) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = packageInstaller.createSession(params)
        try {
            check(prefs.edit().putInt("sessionId", id).putLong("targetVersion", version).commit())
            packageInstaller.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val callback = Intent(app, UpdateInstallReceiver::class.java).setAction(INSTALL_RESULT)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(app, id, callback, flags)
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
            if (status != PackageInstaller.STATUS_FAILURE_ABORTED)
                recordUpdate(tv.torrframe.core.telemetry.TelemetryCounter.UpdatesFailed)
            mutable.update { it.copy(installing = false, launch = null, failed = true, message = text(
                if (status == PackageInstaller.STATUS_FAILURE_ABORTED) R.string.update_install_cancelled else R.string.update_install_failed)) }
        }
    }

    internal fun packageReplaced(onComplete: () -> Unit) {
        graph.scope.launch(Dispatchers.IO) { cleanup() }.invokeOnCompletion { onComplete() }
    }

    @Synchronized private fun cleanup() {
        val target = prefs.getLong("targetVersion", 0)
        if (target in 1..BuildConfig.VERSION_CODE.toLong()) {
            directory.deleteRecursively()
            prefs.edit().remove("targetVersion").remove("sessionId")
                .putBoolean("reportUpgrade", graph.telemetry.consent.value == tv.torrframe.core.telemetry.TelemetryConsent.Enabled ||
                    tv.torrframe.core.telemetry.TelemetryPreferences(app, BuildConfig.DEBUG).read().fromStoredChoice().explicitlyEnabled)
                .apply()
            mutable.update { it.copy(asset = null, offer = null, downloaded = null, installing = false, launch = null, message = text(R.string.update_installed)) }
        } else {
            val id = prefs.getInt("sessionId", -1)
            // Startup after process death. The confirmation Intent cannot survive process death.
            if (id >= 0 && !state.value.installing) {
                runCatching { packageInstaller.abandonSession(id) }
                prefs.edit().remove("sessionId").remove("targetVersion").apply()
            }
            File(directory, "pending.apk").delete()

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
    }
}
