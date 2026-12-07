package tv.torrframe.features.updates

import java.io.File
import java.util.zip.ZipFile

private val supportedAbis = setOf("arm64-v8a", "armeabi-v7a")
private val requiredLibraries = listOf("libtorrserver.so", "libffmpegJNI.so", "libvlc.so", "libvlcjni.so", "libc++_shared.so")

internal data class UpdateApk(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signers: Set<String>,
    val minSdk: Int,
    val debuggable: Boolean,
)

internal enum class ApkIssue { Package, Signature, OldVersion, Incompatible, Invalid }

internal fun checkUpdateApk(
    apk: UpdateApk,
    packageName: String,
    releaseVersion: String,
    installedCode: Long,
    installedSigners: Set<String>,
    deviceSdk: Int,
    deviceAbis: Set<String>,
): ApkIssue? = when {
    apk.packageName != packageName -> ApkIssue.Package
    apk.minSdk > deviceSdk || supportedAbis.none { it in deviceAbis } -> ApkIssue.Incompatible
    apk.debuggable || AppReleases.compare(apk.versionName, releaseVersion) != 0 -> ApkIssue.Invalid
    installedSigners.isEmpty() || installedSigners != apk.signers -> ApkIssue.Signature
    apk.versionCode <= installedCode -> ApkIssue.OldVersion
    else -> null
}

internal fun hasUpdateLibraries(file: File): Boolean = ZipFile(file).use { apk ->
    supportedAbis.all { abi ->
        requiredLibraries.all { library -> (apk.getEntry("lib/$abi/$library")?.size ?: 0) > 0 }
    }
}
