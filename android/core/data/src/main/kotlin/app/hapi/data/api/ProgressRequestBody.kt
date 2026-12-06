package app.hapi.data.api

import okhttp3.MediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer

/**
 * Request body wrapper that reports bytes handed to the network.
 *
 * Writes are forwarded in [CHUNK_BYTES] slices: a buffered sink would
 * otherwise pass the whole (multi-MB) payload down in one call, and the
 * progress would jump from 0 to 100% only when the socket had drained it.
 * Retries by OkHttp restart the count from zero.
 */
class ProgressRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (sentBytes: Long, totalBytes: Long) -> Unit,
) : RequestBody() {
    override fun contentType(): MediaType? = delegate.contentType()

    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var sent = 0L
        onProgress(0, total)
        val counting = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                var remaining = byteCount
                while (remaining > 0) {
                    val n = minOf(CHUNK_BYTES, remaining)
                    super.write(source, n)
                    remaining -= n
                    sent += n
                    onProgress(sent, total)
                }
            }
        }
        val buffered = counting.buffer()
        delegate.writeTo(buffered)
        buffered.flush()
    }

    private companion object {
        const val CHUNK_BYTES = 64L * 1024
    }
}
