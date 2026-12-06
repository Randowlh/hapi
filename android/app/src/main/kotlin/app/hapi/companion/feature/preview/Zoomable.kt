package app.hapi.companion.feature.preview

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize

/** Pinch / double-tap zoom state shared by the image and PDF viewers. */
@Stable
class ZoomState(private val maxScale: Float = 5f) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    internal var size: IntSize = IntSize.Zero

    val isZoomed: Boolean get() = scale > 1.01f

    /** Zooms around [centroid] (layout coordinates) and pans by [pan]. */
    fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val newScale = (scale * zoom).coerceIn(1f, maxScale)
        val applied = newScale / scale
        // Keep the point under the fingers fixed while scaling.
        val center = Offset(size.width / 2f, size.height / 2f)
        val next = (offset - (centroid - center)) * applied + (centroid - center) + pan
        scale = newScale
        offset = clamp(next)
    }

    fun toggle(at: Offset) {
        if (isZoomed) reset() else transform(at, Offset.Zero, 2.5f)
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    private fun clamp(value: Offset): Offset {
        val maxX = (size.width * (scale - 1f)) / 2f
        val maxY = (size.height * (scale - 1f)) / 2f
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }
}

/**
 * Two-finger zoom/pan plus double-tap toggle. Single-finger drags pass through
 * untouched while not zoomed, so a scrolling child (PDF pages) keeps working;
 * once zoomed, one finger pans the zoomed content.
 */
fun Modifier.zoomGestures(state: ZoomState): Modifier = this
    .onSizeChanged { state.size = it }
    .pointerInput(state) {
        detectTapGestures(onDoubleTap = { state.toggle(it) })
    }
    .pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.count { it.pressed }
                if (pressed >= 2 || (pressed == 1 && state.isZoomed)) {
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    val centroid = event.calculateCentroid(useCurrent = true)
                    if (zoom != 1f || pan != Offset.Zero) {
                        state.transform(centroid, pan, zoom)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }

/** Applies [state]'s transform to the content drawn inside. */
fun Modifier.zoomTransform(state: ZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
}

/** Full-size zoomable container (images). */
@Composable
fun ZoomableBox(
    modifier: Modifier = Modifier,
    state: ZoomState = remember { ZoomState() },
    content: @Composable BoxScope.() -> Unit,
) {
    // Clip: a zoomed graphicsLayer would otherwise paint over neighbouring panes.
    Box(modifier.fillMaxSize().clipToBounds().zoomGestures(state)) {
        Box(Modifier.fillMaxSize().zoomTransform(state), content = content)
    }
}
