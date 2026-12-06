package app.hapi.companion.feature.preview

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.ui.theme.HapiTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Real-device check of the platform-PdfRenderer viewer: a generated 3-page
 * PDF must lay out, render white pages with their ink, and show the page
 * counter. The capture lands in the app's external files dir for review.
 */
class PdfViewerTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun samplePdf(): File {
        val document = PdfDocument()
        val paint = Paint().apply { textSize = 28f; color = Color.BLACK; isAntiAlias = true }
        val accent = Paint().apply { color = Color.rgb(61, 104, 55) }
        repeat(3) { index ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            page.canvas.drawRect(40f, 40f, 555f, 120f, accent)
            page.canvas.drawText("HAPI preview — page ${index + 1}", 60f, 180f, paint)
            page.canvas.drawText("折叠屏三栏预览测试", 60f, 230f, paint)
            document.finishPage(page)
        }
        val file = File(context.cacheDir, "pdf-viewer-test.pdf")
        file.outputStream().use { document.writeTo(it) }
        document.close()
        return file
    }

    @Test
    fun rendersPagesAndCounter() {
        val file = samplePdf()
        val handle = PdfDocumentHandle.open(file)
        try {
            assertEquals(3, handle.pageCount)
            val bitmap = handle.render(0, 600)!!
            // Page canvas is white, the accent bar carries ink.
            assertEquals(Color.WHITE, bitmap.getPixel(5, 5))
            assertTrue(bitmap.getPixel(300, 80 * 600 / 595) != Color.WHITE)
        } finally {
            handle.close()
        }

        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                PdfViewer(file, Modifier.fillMaxSize())
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTextExists("1 / 3")
        }
        compose.onNodeWithText("1 / 3").assertExists()
        compose.waitForIdle()
        Thread.sleep(500) // let the first page bitmaps land
        compose.waitForIdle()
        val shot = compose.onRoot().captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null), "pdf-viewer.png").outputStream().use {
            shot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextExists(text: String): Boolean =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
}
