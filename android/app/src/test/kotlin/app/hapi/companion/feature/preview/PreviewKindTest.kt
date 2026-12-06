package app.hapi.companion.feature.preview

import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.adaptive.previewPaneWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreviewKindTest {

    private val table = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "mp4" to "video/mp4",
        "m4a" to "audio/mp4",
        "txt" to "text/plain",
    )

    private fun kind(mime: String?, name: String) = previewKind(mime, name) { table[it] }

    @Test
    fun `wire mime type wins when specific`() {
        assertEquals(PreviewKind.PDF, kind("application/pdf", "report"))
        assertEquals(PreviewKind.IMAGE, kind("image/jpeg", "photo"))
        assertEquals(PreviewKind.VIDEO, kind("video/webm", "clip"))
        assertEquals(PreviewKind.AUDIO, kind("audio/mpeg", "memo"))
        assertEquals(PreviewKind.TEXT, kind("application/json", "data"))
    }

    @Test
    fun `octet-stream or missing mime falls back to the extension`() {
        assertEquals(PreviewKind.PDF, kind("application/octet-stream", "报告.PDF"))
        assertEquals(PreviewKind.IMAGE, kind(null, "chart.png"))
        assertEquals(PreviewKind.TEXT, kind("application/octet-stream", "build.gradle.kts"))
        assertEquals(PreviewKind.TEXT, kind(null, "README.md"))
    }

    @Test
    fun `svg previews as source and unknown binaries are unsupported`() {
        assertEquals(PreviewKind.TEXT, kind("image/svg+xml", "logo.svg"))
        assertEquals(PreviewKind.UNSUPPORTED, kind("application/octet-stream", "app-debug.apk"))
        assertEquals(PreviewKind.UNSUPPORTED, kind("application/zip", "bundle.zip"))
    }

    @Test
    fun `preview pane leaves the chat usable`() {
        // Unfolded book foldable, list hidden: about half each.
        val fold = previewPaneWidth(windowWidth = 840.dp, listWidth = 0.dp)
        assertEquals(462f, fold.value, absoluteTolerance = 0.5f)
        // Narrowest wide window: the chat keeps its 300dp floor.
        val narrow = previewPaneWidth(windowWidth = 600.dp, listWidth = 0.dp)
        assertTrue(600f - narrow.value >= 300f)
        // Tablet landscape with the list kept: capped at 760dp.
        assertEquals(760f, previewPaneWidth(windowWidth = 2000.dp, listWidth = 380.dp).value)
    }
}
