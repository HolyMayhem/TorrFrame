package tv.torrframe.features.updates

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val payload = "verified APK fixture\n".repeat(9000)
    private val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun streamsAndVerifiesBytesAndReportsProgress() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody(payload, 8192))
            val progress = mutableListOf<UpdateProgress>()
            val file = folder.newFile()
            transfer(asset(server), file, progress::add)
            assertEquals(payload, file.readText())
            assertEquals(payload.length.toLong(), progress.last().bytes)
            assertTrue(progress.zipWithNext().all { (a, b) -> a.bytes < b.bytes })
            assertTrue(progress.all { it.bytesPerSecond > 0 && it.total == file.length() })
        }
    }

    @Test fun rejectsIncorrectSizeDigestAndOversizedResponse() = runBlocking {
        MockWebServer().use { server ->
            val file = folder.newFile()
            val asset = asset(server)
            server.enqueue(MockResponse().setBody(payload))
            assertEquals(DownloadFailure.Integrity, failure(asset.copy(size = 1), file))
            server.enqueue(MockResponse().setBody(payload))
            assertEquals(DownloadFailure.Integrity, failure(asset.copy(digest = "0".repeat(64)), file))
            server.enqueue(MockResponse().setHeader("Content-Length", MAX_UPDATE_BYTES + 1))
            assertEquals(DownloadFailure.TooLarge, failure(asset, file))
        }
    }

    @Test fun interruptionCanBeRetriedWithoutAppendingToPartialFile() = runBlocking {
        MockWebServer().use { server ->
            val file = folder.newFile()
            server.enqueue(MockResponse().setBody(payload).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            assertTrue(runCatching { transfer(asset(server), file) }.isFailure)
            assertTrue(file.length() < payload.length)
            server.enqueue(MockResponse().setBody(payload))
            transfer(asset(server), file)
            assertEquals(payload, file.readText())
        }
    }

    @Test fun cancellationClosesAStalledResponse() = runBlocking {
        MockWebServer().use { server ->
            val file = folder.newFile()
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch { transfer(asset(server), file) }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
            withTimeout(3_000) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
            assertEquals(0L, file.length())
        }
    }

    private fun asset(server: MockWebServer) = UpdateAsset(
        server.url("/fixture.apk").toString(), digest, "1.9.5", "Fixture", "", "", payload.length.toLong(),
    )

    private suspend fun failure(asset: UpdateAsset, file: java.io.File) =
        (runCatching { transfer(asset, file) }.exceptionOrNull() as UpdateDownloadFailure).reason

    private suspend fun transfer(asset: UpdateAsset, file: java.io.File, progress: (UpdateProgress) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            var elapsed = 0L
            transferUpdate(OkHttpClient(), asset, file, { elapsed += 500; elapsed }, progress)
        }
}
