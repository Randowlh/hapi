package app.hapi.companion.feature.chat.attachments

import app.hapi.data.api.ApiError
import app.hapi.data.api.GatewayUploadApi
import app.hapi.data.api.GatewayUploadInitRequest
import app.hapi.data.api.ProgressRequestBody
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Which leg of a gateway upload is running. */
enum class UploadPhase {
    /** Phone → file gateway (chunk PUTs). */
    UPLOAD,

    /** File gateway → agent machine (the hub asked it to pull the file). */
    TRANSFER,
}

data class AttachmentUploadProgress(
    val phase: UploadPhase,
    val loadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long = 0,
) {
    val fraction: Float get() = if (totalBytes > 0) (loadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/** The gateway path cannot serve this upload: use the classic hub upload instead. */
class GatewayUploadUnavailable(message: String) : IOException(message)

/**
 * Phone → HAPI file gateway attachment upload; a port of the web
 * `uploadViaGateway` (`web/src/lib/gatewayUpload.ts`):
 *
 * 1. `initGatewayUpload` (hub, JWT) → `uploadId`, `putUrl`, `chunkSize`, `parallel`;
 * 2. chunks PUT straight to `${putUrl}?offset=N` with [chunkClient] — a plain
 *    client: no JWT, the upload id is the credential — `parallel` at a time,
 *    each retried up to 5× with backoff (4xx other than 408/429 is final);
 * 3. `completeGatewayUpload` → `jobId`;
 * 4. poll `getGatewayUploadJob` every 700 ms until the agent machine has the
 *    file; its local `path` goes into `AttachmentMetadata.path`.
 *
 * Falls back ([GatewayUploadUnavailable]) when the hub cannot open a gateway
 * upload (old hub/runner, gateway off) or the gateway is unreachable before
 * any chunk landed. "Too large" is a real error, never a fallback.
 * Cancellation aborts the in-flight PUTs and the remote upload/job.
 */
class GatewayAttachmentUploader(
    private val api: GatewayUploadApi,
    private val chunkClient: OkHttpClient,
    private val pollIntervalMs: Long = 700,
    private val backoffBaseMs: Long = 600,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    suspend fun upload(
        sessionId: String,
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        onProgress: (AttachmentUploadProgress) -> Unit,
    ): String {
        val size = bytes.size.toLong()
        val init = try {
            api.initGatewayUpload(sessionId, GatewayUploadInitRequest(filename, size, mimeType))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiError) {
            if (error.status == 413 || error.code == "upload_too_large") throw error
            throw GatewayUploadUnavailable(error.message ?: "unavailable")
        } catch (error: Exception) {
            throw GatewayUploadUnavailable(error.message ?: "unavailable")
        }
        val uploadId = init.uploadId
        val putUrl = init.putUrl
        if (!init.success || uploadId == null || putUrl == null) {
            if (init.code in FALLBACK_CODES) throw GatewayUploadUnavailable(init.error ?: "unavailable")
            throw IOException(init.error ?: "Upload failed")
        }
        val chunkSize = maxOf(256L * 1024, init.chunkSize ?: (8L * 1024 * 1024))
        val parallel = (init.parallel ?: 4).coerceIn(1, 8)

        var remoteId: String = uploadId
        try {
            sendChunks(bytes, putUrl, chunkSize, parallel, onProgress)
            onProgress(AttachmentUploadProgress(UploadPhase.TRANSFER, 0, size))
            val completed = api.completeGatewayUpload(sessionId, uploadId)
            val jobId = completed.jobId
            if (!completed.success || jobId == null) throw IOException(completed.error ?: "Upload failed")
            remoteId = jobId
            return awaitTransfer(sessionId, jobId, size, onProgress)
        } catch (error: Throwable) {
            // Cancelled, failed or falling back: drop the opened gateway upload / stop the pull.
            withContext(NonCancellable) { runCatching { api.abortGatewayUpload(sessionId, remoteId) } }
            throw error
        }
    }

    private suspend fun sendChunks(
        bytes: ByteArray,
        putUrl: String,
        chunkSize: Long,
        parallel: Int,
        onProgress: (AttachmentUploadProgress) -> Unit,
    ) {
        val size = bytes.size.toLong()
        val offsets = (0 until size step chunkSize).toList()
        val nextIndex = AtomicInteger(0)
        val doneBytes = AtomicLong(0)
        val inFlight = java.util.concurrent.ConcurrentHashMap<Long, Long>()
        val anyAccepted = java.util.concurrent.atomic.AtomicBoolean(false)
        val meter = SpeedMeter(nanoTime)
        val reportLock = Any()
        fun report() = synchronized(reportLock) {
            val loaded = (doneBytes.get() + inFlight.values.sum()).coerceAtMost(size)
            onProgress(AttachmentUploadProgress(UploadPhase.UPLOAD, loaded, size, meter.sample(loaded)))
        }
        report()

        coroutineScope {
            repeat(minOf(parallel, maxOf(1, offsets.size))) {
                launch(Dispatchers.IO) {
                    while (true) {
                        val index = nextIndex.getAndIncrement()
                        if (index >= offsets.size) break
                        val offset = offsets[index]
                        val length = minOf(chunkSize, size - offset).toInt()
                        var attempt = 1
                        while (true) {
                            try {
                                putChunk("$putUrl?offset=$offset", bytes, offset.toInt(), length) { sent ->
                                    inFlight[offset] = sent
                                    report()
                                }
                                inFlight.remove(offset)
                                doneBytes.addAndGet(length.toLong())
                                anyAccepted.set(true)
                                report()
                                break
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: ChunkHttpError) {
                                inFlight.remove(offset)
                                val retryable = error.status == 408 || error.status == 429 || error.status >= 500
                                if (!retryable || attempt >= CHUNK_ATTEMPTS) {
                                    throw IOException("File gateway HTTP ${error.status}")
                                }
                            } catch (error: IOException) {
                                inFlight.remove(offset)
                                // Gateway unreachable from this phone before anything
                                // went through: the hub relay still works.
                                if (!anyAccepted.get() && attempt >= 2) {
                                    throw GatewayUploadUnavailable("File gateway unreachable from this device")
                                }
                                if (attempt >= CHUNK_ATTEMPTS) throw error
                            }
                            delay(minOf(8_000L, backoffBaseMs shl (attempt - 1)))
                            attempt += 1
                        }
                    }
                }
            }
        }
    }

    private class ChunkHttpError(val status: Int) : Exception("HTTP $status")

    private suspend fun putChunk(url: String, bytes: ByteArray, offset: Int, length: Int, onSent: (Long) -> Unit) {
        val body = ProgressRequestBody(bytes.toRequestBody(OCTET_STREAM, offset, length)) { sent, _ -> onSent(sent) }
        val request = Request.Builder().url(url).put(body).build()
        chunkClient.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) throw ChunkHttpError(response.code)
        }
    }

    private suspend fun awaitTransfer(
        sessionId: String,
        jobId: String,
        size: Long,
        onProgress: (AttachmentUploadProgress) -> Unit,
    ): String {
        val meter = SpeedMeter(nanoTime)
        var transientErrors = 0
        while (true) {
            delay(pollIntervalMs)
            val status = try {
                api.getGatewayUploadJob(sessionId, jobId).also { transientErrors = 0 }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (++transientErrors > 20) throw error
                continue
            }
            if (!status.success) throw IOException(status.error ?: "Upload failed")
            val loaded = status.receivedBytes ?: 0
            onProgress(AttachmentUploadProgress(UploadPhase.TRANSFER, loaded, size, meter.sample(loaded)))
            val path = status.path
            when (status.state) {
                "done" -> if (path != null) return path
                "error" -> throw IOException(status.error ?: "Agent machine could not download the file")
                "aborted" -> throw CancellationException("Upload cancelled")
            }
        }
    }

    /** Web `SpeedMeter`: bytes/s over the last ~4 s of samples. */
    private class SpeedMeter(private val nanoTime: () -> Long) {
        private val samples = ArrayDeque<Pair<Long, Long>>()

        fun sample(bytes: Long): Long {
            val now = nanoTime()
            samples.addLast(now to bytes)
            while (samples.size > 2 && now - samples.first().first > 4_000_000_000L) samples.removeFirst()
            val (t0, b0) = samples.first()
            val seconds = (now - t0) / 1e9
            return if (seconds > 0.25) ((bytes - b0) / seconds).toLong().coerceAtLeast(0) else 0
        }
    }

    private companion object {
        val FALLBACK_CODES = setOf("gateway_upload_disabled", "gateway_upload_unavailable", "rpc_target_missing")
        const val CHUNK_ATTEMPTS = 5
        val OCTET_STREAM = "application/octet-stream".toMediaType()
    }
}

/** Suspends on an OkHttp call; cancelling the coroutine cancels the call. */
private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { response.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }
    })
}
