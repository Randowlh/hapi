package app.hapi.protocol.chat

import app.hapi.protocol.wire.DecryptedMessage
import app.hapi.protocol.wire.HapiJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonElement

/**
 * `gateway` on `generated-image` agent messages (file-gateway delivery):
 * parsed with the web's `parseGatewayMediaRef` rules and carried to the block.
 */
class GatewayMediaRefTest {

    private val sha = "a".repeat(64)
    private val url = "https://file.randow.cn/f/byyq47lH_C7zi9ojNW7Ot"

    private fun block(gateway: String?): GeneratedImageBlock {
        val gatewayJson = gateway?.let { ""","gateway":$it""" } ?: ""
        val content: JsonElement = HapiJson.parseToJsonElement(
            """{"role":"agent","content":{"type":"codex","data":{"type":"generated-image","imageId":"img-1",""" +
                """"fileName":"app.apk","mimeType":"application/octet-stream","id":"u-1",""" +
                """"source":{"ingress":"mcp","toolName":"display_media"}$gatewayJson}}}""",
        )
        val normalized = normalizeDecryptedMessage(DecryptedMessage(id = "m1", content = content, createdAt = 1))
        return reduceChatBlocks(listOfNotNull(normalized), agentState = null, now = { 0 })
            .blocks.filterIsInstance<GeneratedImageBlock>().single()
    }

    @Test
    fun `gateway ref reaches the generated image block`() {
        val block = block("""{"url":"$url","size":24117248,"sha256":"$sha"}""")
        assertEquals(GatewayMediaRef(url, 24117248, sha), block.gateway)
        assertEquals("app.apk", block.fileName)
    }

    @Test
    fun `legacy cards without a gateway keep working`() {
        assertNull(block(null).gateway)
    }

    @Test
    fun `sha256 is optional and dropped when malformed`() {
        assertEquals(GatewayMediaRef(url, 0, null), block("""{"url":"$url","size":0}""").gateway)
        assertEquals(GatewayMediaRef(url, 10, null), block("""{"url":"$url","size":10,"sha256":"ABC"}""").gateway)
    }

    @Test
    fun `invalid refs are rejected like the web parser`() {
        // http, wrong path, short token, whitespace in host
        assertNull(block("""{"url":"http://file.randow.cn/f/byyq47lH_C7zi9ojNW7Ot","size":1}""").gateway)
        assertNull(block("""{"url":"https://file.randow.cn/x/byyq47lH_C7zi9ojNW7Ot","size":1}""").gateway)
        assertNull(block("""{"url":"https://file.randow.cn/f/short","size":1}""").gateway)
        // size: missing, negative, fractional, string
        assertNull(block("""{"url":"$url"}""").gateway)
        assertNull(block("""{"url":"$url","size":-1}""").gateway)
        assertNull(block("""{"url":"$url","size":1.5}""").gateway)
        assertNull(block("""{"url":"$url","size":"12"}""").gateway)
        assertNull(block(""""not-an-object"""").gateway)
    }
}
