package app.hapi.companion.feature.preview

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.hapi.companion.R
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One open PDF. [PdfRenderer] allows a single open page at a time and is not
 * thread-safe, so rendering and closing are serialised on [lock].
 */
internal class PdfDocumentHandle private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
) {
    private val lock = Any()
    private var closed = false

    val pageCount: Int = renderer.pageCount

    /** Page aspect ratios (width / height), read once up front for stable layout. */
    val aspectRatios: List<Float> = (0 until pageCount).map { index ->
        renderer.openPage(index).use { page -> page.width.toFloat() / page.height.coerceAtLeast(1) }
    }

    /** Renders page [index] [widthPx] wide on a white canvas; null once closed. */
    fun render(index: Int, widthPx: Int): Bitmap? = synchronized(lock) {
        if (closed || index !in 0 until pageCount || widthPx <= 0) return null
        renderer.openPage(index).use { page ->
            val heightPx = (widthPx / aspectRatios[index]).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(widthPx, heightPx)
            bitmap.eraseColor(AndroidColor.WHITE) // PDF pages are transparent by default
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    fun close() = synchronized(lock) {
        if (closed) return
        closed = true
        renderer.close()
        descriptor.close()
    }

    companion object {
        fun open(file: File): PdfDocumentHandle {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            return try {
                PdfDocumentHandle(descriptor, PdfRenderer(descriptor))
            } catch (t: Throwable) {
                descriptor.close()
                throw t
            }
        }
    }
}

private sealed interface PdfLoad {
    data object Loading : PdfLoad
    data object Failed : PdfLoad
    class Ready(val document: PdfDocumentHandle) : PdfLoad
}

/** Upper bound on a rendered page bitmap's width (memory: ~1440×2040×4 ≈ 12 MB). */
private const val MAX_RENDER_WIDTH_PX = 1440
private const val MAX_ZOOM = 3f

/** Scrollable, pinch/double-tap zoomable PDF rendered with the platform [PdfRenderer]. */
@Composable
fun PdfViewer(file: File, modifier: Modifier = Modifier) {
    val load by produceState<PdfLoad>(PdfLoad.Loading, file) {
        val document = withContext(Dispatchers.IO) { runCatching { PdfDocumentHandle.open(file) }.getOrNull() }
        value = if (document == null) PdfLoad.Failed else PdfLoad.Ready(document)
        awaitDispose { document?.close() }
    }
    when (val state = load) {
        PdfLoad.Loading -> PreviewLoading(modifier)
        PdfLoad.Failed -> PreviewMessage(stringResource(R.string.preview_pdf_failed), modifier)
        is PdfLoad.Ready -> PdfPages(state.document, modifier)
    }
}

@Composable
private fun PdfPages(document: PdfDocumentHandle, modifier: Modifier) {
    var zoom by remember { mutableFloatStateOf(1f) }
    val horizontal = rememberScrollState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    fun zoomTo(target: Float, focusX: Float) {
        val next = target.coerceIn(1f, MAX_ZOOM)
        val ratio = next / zoom
        if (ratio == 1f) return
        zoom = next
        val first = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        scope.launch {
            // Keep the focal column and the current page where they were.
            horizontal.scrollTo(((horizontal.value + focusX) * ratio - focusX).roundToInt().coerceAtLeast(0))
            listState.scrollToItem(first, (offset * ratio).roundToInt())
        }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // Two-finger pinch is claimed before the scrollers see it; one
            // finger falls through to the native horizontal/vertical scrolling.
            .pointerInput(document) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            val factor = event.calculateZoom()
                            if (factor != 1f) zoomTo(zoom * factor, event.calculateCentroid().x)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(document) {
                detectTapGestures(onDoubleTap = { zoomTo(if (zoom > 1.01f) 1f else 2f, it.x) })
            },
    ) {
        val viewport = maxWidth
        val contentWidth = viewport * zoom
        // Quantise so a pinch does not re-render every page on every frame.
        val renderWidthPx = with(density) { contentWidth.roundToPx() }
            .let { (it / 160f).roundToInt() * 160 }
            .coerceIn(160, MAX_RENDER_WIDTH_PX)

        Box(Modifier.fillMaxSize().horizontalScroll(horizontal, enabled = zoom > 1.01f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(contentWidth).fillMaxHeight(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(document.pageCount, key = { it }) { index ->
                    PdfPage(document, index, renderWidthPx)
                }
            }
        }

        if (document.pageCount > 0) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.preview_pdf_page,
                        listState.firstVisibleItemIndex + 1,
                        document.pageCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun PdfPage(document: PdfDocumentHandle, index: Int, renderWidthPx: Int) {
    var bitmap by remember(document, index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(document, index, renderWidthPx) {
        // The previous (lower/higher resolution) bitmap stays up until this lands.
        withContext(Dispatchers.IO) { document.render(index, renderWidthPx) }?.let { bitmap = it.asImageBitmap() }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(document.aspectRatios[index])
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val page = bitmap
        if (page == null) {
            CircularProgressIndicator(Modifier.padding(24.dp))
        } else {
            Image(page, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun PreviewLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
internal fun PreviewMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
