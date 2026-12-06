package app.hapi.companion.feature.chat.blocks

import app.hapi.protocol.chat.GatewayMediaRef
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer

/** File-gateway download: progress, Range resume, size and sha256 verification. */
class GatewayDownloadTest {
    private lateinit var server: MockWebServer
    private lateinit var cacheDir: File
    private val client = OkHttpClient()
    private val payload = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    @BeforeTest fun setUp() {
        server = MockWebServer().apply { start() }
        cacheDir = kotlin.io.path.createTempDirectory("gw").toFile()
    }

    @AfterTest fun tearDown() {
        server.shutdown()
        cacheDir.deleteRecursively()
    }

    private fun ref(sha256: String? = sha, size: Long = payload.size.toLong()) =
        GatewayMediaRef(server.url("/f/token").toString(), size, sha256)

    private fun body(bytes: ByteArray) = Buffer().write(bytes)

    @Test
    fun `downloads with progress, verifies sha256 and caches`() = runTest {
        // The gateway 302s /f/<token> to the presigned object.
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/m/bucket/object?sig=x"))
        server.enqueue(MockResponse().setBody(body(payload)))
        val seen = mutableListOf<DownloadProgress>()

        val file = downloadGatewayFile(client, ref(), cacheDir, "img-1", "app.apk", { seen += it })

        assertContentEquals(payload, file.readBytes())
        assertEquals(DownloadProgress(0, payload.size.toLong(), seen.first().elapsedMillis), seen.first())
        assertEquals(payload.size.toLong(), seen.last().receivedBytes)
        assertEquals(1f, seen.last().fraction)
        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals("/m/bucket/object?sig=x", server.takeRequest().path)

        // Second open: served from the cache, no request.
        val again = downloadGatewayFile(client, ref(), cacheDir, "img-1", "app.apk")
        assertEquals(file, again)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `interrupted download resumes with Range`() = runTest {
        val dest = generatedMediaCacheFile(cacheDir, "img-2", "big.bin")
        dest.parentFile!!.mkdirs()
        File(dest.parentFile, dest.name + ".part").writeBytes(payload.copyOfRange(0, 100_000))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 100000-299999/300000")
                .setBody(body(payload.copyOfRange(100_000, payload.size))),
        )
        var last: DownloadProgress? = null

        val file = downloadGatewayFile(client, ref(), cacheDir, "img-2", "big.bin", { last = it })

        assertEquals("bytes=100000-", server.takeRequest().getHeader("Range"))
        assertContentEquals(payload, file.readBytes())
        assertEquals(100_000L, last!!.resumedFromBytes)
        assertEquals(payload.size.toLong(), last!!.receivedBytes)
    }

    @Test
    fun `server ignoring Range restarts from zero`() = runTest {
        val dest = generatedMediaCacheFile(cacheDir, "img-3", "x.bin")
        dest.parentFile!!.mkdirs()
        File(dest.parentFile, dest.name + ".part").writeBytes(ByteArray(5_000) { 9 })
        server.enqueue(MockResponse().setBody(body(payload)))

        val file = downloadGatewayFile(client, ref(), cacheDir, "img-3", "x.bin")

        assertContentEquals(payload, file.readBytes())
    }

    @Test
    fun `checksum mismatch discards the partial file`() = runTest {
        server.enqueue(MockResponse().setBody(body(payload)))
        val dest = generatedMediaCacheFile(cacheDir, "img-4", "y.bin")

        assertFailsWith<java.io.IOException> {
            downloadGatewayFile(client, ref(sha256 = "0".repeat(64)), cacheDir, "img-4", "y.bin")
        }
        assertFalse(dest.exists())
        assertFalse(File(dest.parentFile, dest.name + ".part").exists())
    }

    @Test
    fun `short transfer keeps the partial file for resuming`() = runTest {
        server.enqueue(MockResponse().setBody(body(payload.copyOfRange(0, 1_000))))
        val dest = generatedMediaCacheFile(cacheDir, "img-5", "z.bin")

        val error = assertFailsWith<java.io.IOException> {
            downloadGatewayFile(client, ref(), cacheDir, "img-5", "z.bin")
        }
        assertTrue(error.message!!.contains("1000 of 300000"))
        assertEquals(1_000L, File(dest.parentFile, dest.name + ".part").length())
        assertFalse(dest.exists())
    }

    @Test
    fun `expired gateway file reports a readable error`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        val error = assertFailsWith<java.io.IOException> {
            downloadGatewayFile(client, ref(), cacheDir, "img-6", "gone.bin")
        }
        assertEquals("File is no longer on the file gateway", error.message)
    }

    @Test
    fun `byte and time formatting`() {
        assertEquals("812 B", formatBytes(812))
        assertEquals("23.3 MB", formatBytes(24_440_000))
        assertEquals("1.6 GB", formatBytes(1_700_000_000))
        assertEquals("0:07", formatElapsed(7_400))
        assertEquals("1:02:09", formatElapsed(3_729_000))
        assertEquals(500_000L, DownloadProgress(1_100_000, 2_000_000, 2_000, 100_000).bytesPerSecond)
    }
}
