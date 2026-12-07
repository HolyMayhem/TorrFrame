package tv.torrframe.features.updates

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream

class UpdateApkTest {
    @get:Rule val folder = TemporaryFolder()
    private val apk = UpdateApk("tv.torrframe", "1.9.5", 22, setOf("release-certificate-fixture"), 26, false)

    @Test fun requiresConsistentPackageVersionSignatureAndDeviceSupport() {
        assertNull(check(apk))
        assertEquals(ApkIssue.Package, check(apk.copy(packageName = "another.app")))
        assertEquals(ApkIssue.Signature, check(apk.copy(signers = setOf("debug-certificate-fixture"))))
        assertEquals(ApkIssue.Signature, check(apk.copy(signers = apk.signers + "extra-signer")))
        assertEquals(ApkIssue.Signature, check(apk.copy(signers = emptySet())))
        assertEquals(ApkIssue.OldVersion, check(apk.copy(versionCode = 21)))
        assertEquals(ApkIssue.OldVersion, check(apk.copy(versionCode = 12)))
        assertEquals(ApkIssue.Invalid, check(apk.copy(debuggable = true)))
        assertEquals(ApkIssue.Invalid, check(apk.copy(versionName = "1.9.5-preview")))
        assertEquals(ApkIssue.Invalid, check(apk.copy(versionName = "1.9.4")))
        assertEquals(ApkIssue.Incompatible, check(apk.copy(minSdk = 38)))
        assertEquals(ApkIssue.Incompatible, check(apk, abis = setOf("x86_64")))
        assertNull(check(apk, abis = setOf("armeabi-v7a")))
    }

    @Test fun rejectsCorruptArchivesAndRequiresBothPlaybackStacks() {
        val file = folder.newFile()
        file.writeText("not an APK")
        assertThrows(ZipException::class.java) { hasUpdateLibraries(file) }
        val needed = listOf("arm64-v8a", "armeabi-v7a").flatMap { abi ->
            listOf("libtorrserver.so", "libffmpegJNI.so", "libvlc.so", "libvlcjni.so", "libc++_shared.so")
                .map { "lib/$abi/$it" }
        }
        zip(file, needed.dropLast(1))
        assertFalse(hasUpdateLibraries(file))
        zip(file, needed)
        assertTrue(hasUpdateLibraries(file))
    }

    private fun check(candidate: UpdateApk, abis: Set<String> = setOf("arm64-v8a")) =
        checkUpdateApk(candidate, "tv.torrframe", "v1.9.5", 21, apk.signers, 37, abis)

    private fun zip(file: File, entries: List<String>) = ZipOutputStream(file.outputStream()).use { output ->
        entries.forEach {
            output.putNextEntry(ZipEntry(it))
            output.write(1)
            output.closeEntry()
        }
    }
}
