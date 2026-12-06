package app.hapi.companion.feature.chat.blocks

import app.hapi.protocol.chat.GatewayMediaRef
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Snapshot of a running download. [totalBytes] is 0 when unknown.
 * [resumedFromBytes] is what an interrupted earlier attempt had already
 * saved; speed counts only the bytes fetched by this attempt.
 */
data class DownloadProgress(
    val receivedBytes: Long,
    val totalBytes: Long,
    val elapsedMillis: Long,
    val resumedFromBytes: Long = 0,
) {
    val fraction: Float?
        get() = if (totalBytes > 0) (receivedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null

    val bytesPerSecond: Long
        get() = if (elapsedMillis > 0) (receivedBytes - resumedFromBytes) * 1000 / elapsedMillis else 0
}

/** Human file size: `812 B`, `4.2 KB`, `23.3 MB`, `1.6 GB` (web `formatBytes`). */
fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit += 1
    }
    val digits = if (value >= 100) "%.0f" else "%.1f"
    return "${digits.format(Locale.US, value)} ${units[unit]}"
}

/** `0:07`, `3:25`, `1:02:09` for an elapsed-time readout. */
fun formatElapsed(millis: Long): String {
    val total = (millis.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%d:%02d".format(Locale.US, m, s)
}

/** Minimum gap between two progress callbacks (the final one always fires). */
private const val PROGRESS_INTERVAL_NANOS = 100_000_000L

/**
 * Downloads a generated file straight from the HAPI file gateway.
 *
 * [client] must be a plain client with NO hub auth interceptor: the gateway
 * URL is itself the credential, and the hub JWT must never be sent to the
 * gateway host. The `/f/<token>` URL 302s to a presigned object; OkHttp
 * follows it.
 *
 * - Completed files are cached under the same name as hub-fetched media, so
 *   a reopened chat shows them instantly.
 * - Bytes land in `<name>.part`; an interrupted download resumes with
 *   `Range` (the gateway answers 206), or restarts if the server ignores it.
 * - Size and, when the hub supplied it, sha256 are verified before the
 *   `.part` file is moved into place. A checksum mismatch discards it.
 */
internal suspend fun downloadGatewayFile(
    client: OkHttpClient,
    ref: GatewayMediaRef,
    cacheDir: File,
    imageId: String,
    fileName: String,
    onProgress: (DownloadProgress) -> Unit = {},
    nanoTime: () -> Long = System::nanoTime,
): File = withContext(Dispatchers.IO) {
    val dest = generatedMediaCacheFile(cacheDir, imageId, fileName)
    if (dest.isFile && (ref.size == 0L || dest.length() == ref.size)) {
        onProgress(DownloadProgress(dest.length(), dest.length(), 0, dest.length()))
        return@withContext dest
    }
    dest.parentFile?.mkdirs()
    val part = File(dest.parentFile, dest.name + ".part")
    var offset = if (part.isFile) part.length() else 0L
    if (ref.size > 0 && offset > ref.size) {
        part.delete()
        offset = 0
    }
    val digest = ref.sha256?.let { MessageDigest.getInstance("SHA-256") }
    if (offset > 0 && digest != null) {
        part.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
    }

    val started = nanoTime()
    val request = Request.Builder().url(ref.url).apply {
        if (offset > 0) header("Range", "bytes=$offset-")
    }.build()
    client.newCall(request).execute().use { response ->
        val append = when {
            response.code == 206 && offset > 0 -> true
            response.isSuccessful -> {
                // Fresh download, or the server ignored Range: start over.
                offset = 0
                digest?.reset()
                false
            }
            response.code == 404 -> throw IOException("File is no longer on the file gateway")
            else -> throw IOException("File gateway HTTP ${response.code}")
        }
        val body = response.body ?: throw IOException("File gateway sent no body")
        val total = when {
            ref.size > 0 -> ref.size
            body.contentLength() >= 0 -> offset + body.contentLength()
            else -> 0L
        }
        var received = offset
        var lastReport = Long.MIN_VALUE
        fun report(force: Boolean) {
            val now = nanoTime()
            if (force || now - lastReport >= PROGRESS_INTERVAL_NANOS) {
                lastReport = now
                onProgress(DownloadProgress(received, total, (now - started) / 1_000_000, offset))
            }
        }
        report(force = true)
        body.byteStream().use { input ->
            FileOutputStream(part, append).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    digest?.update(buffer, 0, n)
                    received += n
                    report(force = false)
                }
            }
        }
        report(force = true)
    }

    val size = part.length()
    if (ref.size > 0 && size != ref.size) {
        // Keep the .part: the next attempt resumes from here.
        throw IOException("Incomplete download: $size of ${ref.size} bytes")
    }
    if (size == 0L && ref.size != 0L) throw IOException("Empty download")
    if (digest != null) {
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != ref.sha256) {
            part.delete()
            throw IOException("Checksum mismatch, please retry")
        }
    }
    if (!part.renameTo(dest)) {
        dest.delete()
        part.copyTo(dest, overwrite = true)
        part.delete()
    }
    dest
}
