package app.hapi.companion.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Text-field state for a String that lives in a ViewModel flow.
 *
 * Binding `value = state.query` straight to a flow breaks CJK/IME input: the
 * edit round-trips through the ViewModel (often through `combine`/`stateIn` on
 * a background dispatcher) and comes back a frame or more later, so the field
 * is re-fed a stale String. That drops the IME composing region — pinyin
 * letters vanish, candidates commit twice or the cursor jumps.
 *
 * The field owns a [TextFieldValue] (text + selection + composition) and only
 * pushes text out. Echoes of values it sent are recognised and ignored; any
 * other external value (a programmatic reset) is adopted.
 */
@Stable
class ImeSafeText internal constructor(initial: String) {
    var value: TextFieldValue by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        private set

    /** Texts sent out and not yet echoed back, oldest first. */
    private val pending = ArrayDeque<String>()

    fun onValueChange(next: TextFieldValue, emit: (String) -> Unit) {
        val textChanged = next.text != value.text
        value = next
        if (textChanged) {
            pending.addLast(next.text)
            while (pending.size > MAX_PENDING) pending.removeFirst()
            emit(next.text)
        }
    }

    internal fun sync(external: String) {
        val echoed = pending.indexOf(external)
        if (echoed >= 0) {
            // Our own edit came back (intermediate echoes may be conflated).
            repeat(echoed + 1) { pending.removeFirst() }
            return
        }
        if (external != value.text) {
            value = TextFieldValue(external, TextRange(external.length))
            pending.clear()
        }
    }

    private companion object {
        const val MAX_PENDING = 64
    }
}

/**
 * Remembers an [ImeSafeText] fed by [external] (the ViewModel's current text).
 * Pass a [key] to start over when the field begins editing something else.
 */
@Composable
fun rememberImeSafeText(external: String, key: Any? = null): ImeSafeText {
    val state = remember(key) { ImeSafeText(external) }
    LaunchedEffect(state, external) { state.sync(external) }
    return state
}
