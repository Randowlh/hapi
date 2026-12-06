package app.hapi.companion.ui.adaptive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.hapi.companion.R

/**
 * Windows at least this wide (in the app's *scaled* dp) show the session list
 * beside the open chat. 600dp is Material's compact/medium boundary: unfolded
 * book-style foldables (≈670–900dp) and tablets qualify, phones and the outer
 * screen of a foldable do not.
 */
val TWO_PANE_MIN_WIDTH: Dp = 600.dp

/** List pane width for a two-pane window of [windowWidth]. */
fun listPaneWidth(windowWidth: Dp): Dp = (windowWidth * 0.38f).coerceIn(280.dp, 380.dp)

/** True when [windowWidth] should render list + detail side by side. */
fun useTwoPane(enabled: Boolean, windowWidth: Dp): Boolean = enabled && windowWidth >= TWO_PANE_MIN_WIDTH

/** From this width the list stays visible next to chat + preview (tablet landscape). */
val THREE_PANE_MIN_WIDTH: Dp = 1200.dp

/** Narrowest chat column the preview pane may squeeze the transcript to. */
private val MIN_CHAT_WIDTH: Dp = 300.dp

/**
 * Preview pane width once the list is (or is not) shown: a bit over half of
 * what remains, clamped so neither the preview nor the chat gets unusable.
 */
fun previewPaneWidth(windowWidth: Dp, listWidth: Dp): Dp {
    val available = windowWidth - listWidth
    val preferred = (available * 0.55f).coerceIn(320.dp, 760.dp)
    return minOf(preferred, available - MIN_CHAT_WIDTH).coerceAtLeast(0.dp)
}

/**
 * Layout facts the navigation host resolves once from the window and hands
 * down: whether the list/detail split is active and how wide the list is.
 */
data class WindowLayout(
    val twoPane: Boolean = false,
    val listWidth: Dp = 0.dp,
    /** Window width in the app's scaled dp. */
    val width: Dp = 0.dp,
) {
    /** Wide enough for side-by-side panes (list split and/or the preview pane). */
    val wide: Boolean get() = width >= TWO_PANE_MIN_WIDTH
}

val LocalWindowLayout = compositionLocalOf { WindowLayout() }

/**
 * [Density] that applies the in-app "UI scale" (dp and text together) and
 * "text size" (text only) on top of the platform density. sp → dp goes
 * through the platform density first so Android 14's nonlinear font scaling
 * keeps working; the text multiplier is applied after it.
 */
private class ScaledDensity(
    private val base: Density,
    private val uiScale: Float,
    private val textScale: Float,
) : Density {
    override val density: Float = base.density * uiScale
    override val fontScale: Float = base.fontScale * textScale

    override fun TextUnit.toDp(): Dp = with(base) { this@toDp.toDp() } * textScale

    override fun Dp.toSp(): TextUnit = with(base) { (this@toSp / textScale).toSp() }
}

/** The current [LocalDensity] with the user's in-app scales applied. */
@Composable
fun rememberScaledDensity(uiScale: Float, textScale: Float): Density {
    val base = LocalDensity.current
    return remember(base, uiScale, textScale) {
        if (uiScale == 1f && textScale == 1f) base else ScaledDensity(base, uiScale, textScale)
    }
}

/**
 * List / detail / preview layout.
 *
 * - Wide window, no preview: list | detail (when [WindowLayout.twoPane]).
 * - Wide window, preview open: the list slides away and the detail shares the
 *   width with the preview; from [THREE_PANE_MIN_WIDTH] all three stay.
 * - Narrow window: the preview slides in over everything.
 *
 * The detail stays at the same position in the slot table in every state, so
 * the open chat keeps its scroll position and composer while panes come and go.
 * [preview] non-null means "a preview is open".
 */
@Composable
fun ListDetailLayout(
    layout: WindowLayout,
    list: @Composable () -> Unit,
    preview: (@Composable () -> Unit)? = null,
    detail: @Composable () -> Unit,
) {
    // Keep drawing the last preview while its pane animates out.
    val lastPreview = remember { arrayOfNulls<@Composable () -> Unit>(1) }
    if (preview != null) lastPreview[0] = preview
    val previewOpen = preview != null
    val threePane = layout.width >= THREE_PANE_MIN_WIDTH
    val listVisible = layout.twoPane && (!previewOpen || threePane)
    val previewWidth = previewPaneWidth(layout.width, if (listVisible) layout.listWidth else 0.dp)

    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = listVisible,
                enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
                exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
            ) {
                Row {
                    Box(Modifier.width(layout.listWidth).fillMaxHeight()) { list() }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
            AnimatedVisibility(
                visible = layout.wide && previewOpen,
                enter = expandHorizontally(expandFrom = Alignment.End) + fadeIn(),
                exit = shrinkHorizontally(shrinkTowards = Alignment.End) + fadeOut(),
            ) {
                Row {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.width(previewWidth).fillMaxHeight()) { lastPreview[0]?.invoke() }
                }
            }
        }
        AnimatedVisibility(
            visible = !layout.wide && previewOpen,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            Surface(Modifier.fillMaxSize()) { lastPreview[0]?.invoke() }
        }
    }
}

/** Right pane of the home screen in two-pane mode, before a chat is opened. */
@Composable
fun NoSessionSelectedPane() {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_sym_chat_bubble),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = stringResource(R.string.two_pane_empty_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                text = stringResource(R.string.two_pane_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
