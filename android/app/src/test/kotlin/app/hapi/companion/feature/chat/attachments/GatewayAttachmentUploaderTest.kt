package app.hapi.companion.feature.chat.attachments

import app.hapi.data.api.ApiError
import app.hapi.data.api.GatewayUploadApi
import app.hapi.data.api.GatewayUploadCompleteResponse
import app.hapi.data.api.GatewayUploadInitRequest
import app.hapi.data.api.GatewayUploadInitResponse
import app.hapi.data.api.UploadFetchStatusResponse
import java.io.IOException
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** Phone → file gateway attachment upload (port of web `uploadViaGateway`). */
class GatewayAttachmentUploaderTest {
    private lateinit var gateway: MockWebServer
    private val client = OkHttpClient()
    private val chunk = 256L * 1024
    private val payload = ByteArray((chunk * 2 + 1000).toInt()) { (it % 253).toByte() }

    private class FakeHub(
        var init: () -> GatewayUploadInitResponse,
        var jobs: ArrayDeque<UploadFetchStatusResponse> = ArrayDeque(),
    ) : GatewayUploadApi {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        override suspend fun initGatewayUpload(sessionId: String, request: GatewayUploadInitRequest): GatewayUploadInitResponse {
            calls += "init:${request.filename}:${request.size}:${request.mimeType}"
            return init()
        }
        override suspend fun completeGatewayUpload(sessionId: String, uploadId: String): GatewayUploadCompleteResponse {
            calls += "complete:$uploadId"
            return GatewayUploadCompleteResponse(success = true, jobId = "job-1")
        }
        override suspend fun getGatewayUploadJob(sessionId: String, jobId: String): UploadFetchStatusResponse {
            calls += "poll:$jobId"
            return jobs.removeFirst()
        }
        override suspend fun abortGatewayUpload(sessionId: String, id: String) {
            calls += "abort:$id"
        }
    }

    @BeforeTest fun setUp() {
        gateway = MockWebServer().apply { start() }
    }

    @AfterTest fun tearDown() = runCatching { gateway.shutdown() }.let { }

    private fun opened() = GatewayUploadInitResponse(
        success = true, uploadId = "up-1", putUrl = gateway.url("/uploads/up-1").toString(),
        chunkSize = chunk, parallel = 2,
    )

    private fun uploader(hub: FakeHub) =
        GatewayAttachmentUploader(hub, client, pollIntervalMs = 1, backoffBaseMs = 1)

    private fun acceptAll() {
        gateway.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody("""{"offset":0,"received":1}""")
        }
    }

    @Test
    fun `chunks go straight to the gateway, then the agent pulls the file`() = runBlocking<Unit> {
        acceptAll()
        val hub = FakeHub(::opened, ArrayDeque(listOf(
            UploadFetchStatusResponse(success = true, state = "running", receivedBytes = 1000, totalBytes = payload.size.toLong()),
            UploadFetchStatusResponse(success = true, state = "done", receivedBytes = payload.size.toLong(), path = "/home/u/.hapi/uploads/a.apk"),
        )))
        val seen = Collections.synchronizedList(mutableListOf<AttachmentUploadProgress>())

        val path = uploader(hub).upload("s1", "a.apk", "application/vnd.android.package-archive", payload) { seen += it }

        assertEquals("/home/u/.hapi/uploads/a.apk", path)
        val puts = (1..3).map { gateway.takeRequest() }.sortedBy { it.requestUrl!!.queryParameter("offset")!!.toLong() }
        assertEquals(listOf("0", "$chunk", "${chunk * 2}"), puts.map { it.requestUrl!!.queryParameter("offset") })
        puts.forEach {
            assertEquals("PUT", it.method)
            assertNull(it.getHeader("Authorization"))
            assertTrue(it.getHeader("Content-Type")!!.startsWith("application/octet-stream"))
        }
        assertContentEquals(payload, puts.fold(ByteArray(0)) { acc, r -> acc + r.body.readByteArray() })
        assertEquals(listOf("init:a.apk:${payload.size}:application/vnd.android.package-archive", "complete:up-1", "poll:job-1", "poll:job-1"), hub.calls)
        val upload = seen.filter { it.phase == UploadPhase.UPLOAD }
        assertEquals(payload.size.toLong(), upload.last().loadedBytes)
        assertEquals(payload.size.toLong(), seen.last { it.phase == UploadPhase.TRANSFER }.loadedBytes)
    }

    @Test
    fun `gateway disabled on the hub falls back`() = runBlocking<Unit> {
        val hub = FakeHub({ throw ApiError(404, "gateway_upload_disabled") })
        assertFailsWith<GatewayUploadUnavailable> { uploader(hub).upload("s1", "a", "x/y", payload) {} }
        val runnerTooOld = FakeHub({ GatewayUploadInitResponse(success = false, code = "gateway_upload_unavailable") })
        assertFailsWith<GatewayUploadUnavailable> { uploader(runnerTooOld).upload("s1", "a", "x/y", payload) {} }
    }

    @Test
    fun `too large is an error, never a fallback`() = runBlocking<Unit> {
        val hub = FakeHub({ throw ApiError(413, "upload_too_large") })
        val error = assertFailsWith<ApiError> { uploader(hub).upload("s1", "a", "x/y", payload) {} }
        assertEquals(413, error.status)
    }

    @Test
    fun `unreachable gateway before any chunk falls back and aborts the opened upload`() = runBlocking<Unit> {
        val hub = FakeHub(::opened)
        gateway.shutdown()
        assertFailsWith<GatewayUploadUnavailable> { uploader(hub).upload("s1", "a", "x/y", payload) {} }
        assertTrue("abort:up-1" in hub.calls)
    }

    @Test
    fun `transient chunk errors are retried, a 4xx is final`() = runBlocking<Unit> {
        var failures = 1
        gateway.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = synchronized(this) {
                if (failures-- > 0) MockResponse().setResponseCode(503) else MockResponse().setBody("{}")
            }
        }
        val hub = FakeHub(::opened, ArrayDeque(listOf(UploadFetchStatusResponse(success = true, state = "done", path = "/p"))))
        assertEquals("/p", uploader(hub).upload("s1", "a", "x/y", payload) {})

        gateway.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(416)
        }
        val failing = FakeHub(::opened)
        val error = assertFailsWith<IOException> { uploader(failing).upload("s1", "a", "x/y", payload) {} }
        assertEquals("File gateway HTTP 416", error.message)
        assertTrue("abort:up-1" in failing.calls)
    }

    @Test
    fun `agent machine failing to pull the file surfaces its error`() = runBlocking<Unit> {
        acceptAll()
        val hub = FakeHub(::opened, ArrayDeque(listOf(UploadFetchStatusResponse(success = true, state = "error", error = "disk full"))))
        val error = assertFailsWith<IOException> { uploader(hub).upload("s1", "a", "x/y", payload) {} }
        assertEquals("disk full", error.message)
        assertTrue("abort:job-1" in hub.calls)
    }
}
