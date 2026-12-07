package tv.torrframe.features.updates

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal enum class DownloadFailure { Network, TooLarge, Integrity }
internal class UpdateDownloadFailure(val reason: DownloadFailure) : IOException()

private fun verify(condition: Boolean, reason: DownloadFailure) {
    if (!condition) throw UpdateDownloadFailure(reason)
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

internal suspend fun transferUpdate(
    client: OkHttpClient,
    asset: UpdateAsset,
    destination: File,
    elapsedMillis: () -> Long,
    publish: (UpdateProgress) -> Unit,
) = coroutineScope {
    val call = client.newCall(Request.Builder().url(asset.url).build())
    // Keep the request cancellable while doing blocking file and socket I/O off the main thread.
    val cancel = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try {
        call.execute().use { response ->
            verify(response.isSuccessful, DownloadFailure.Network)
            val length = response.body.contentLength()
            verify(length <= MAX_UPDATE_BYTES, DownloadFailure.TooLarge)
            verify(asset.size <= 0 || length < 0 || length == asset.size, DownloadFailure.Integrity)
            val total = asset.size.takeIf { it > 0 } ?: length
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            var sampledBytes = 0L
            var sampledAt = elapsedMillis()
            response.body.byteStream().use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        verify(bytes <= MAX_UPDATE_BYTES, DownloadFailure.TooLarge)
                        verify(total <= 0 || bytes <= total, DownloadFailure.Integrity)
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        val now = elapsedMillis()
                        if (now - sampledAt >= 500) {
                            val rate = (bytes - sampledBytes) * 1000 / (now - sampledAt)
                            publish(UpdateProgress(bytes, total, rate))
                            sampledBytes = bytes
                            sampledAt = now
                        }
                    }
                }
            }
            verify(total <= 0 || bytes == total, DownloadFailure.Integrity)
            verify(digest.digest().hex() == asset.digest, DownloadFailure.Integrity)
        }
    } catch (e: IOException) {
        ensureActive()
        throw e
    } finally {
        cancel.cancel()
    }
}
