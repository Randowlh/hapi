package app.hapi.companion.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.test.Test
import kotlin.test.assertEquals

class ImeSafeTextTest {

    private fun composing(text: String, start: Int, end: Int = text.length) =
        TextFieldValue(text, TextRange(text.length), composition = TextRange(start, end))

    @Test
    fun `late echoes of our own edits never clobber the IME composition`() {
        val sent = mutableListOf<String>()
        val state = ImeSafeText("")

        // Pinyin "ni" then "nih" while the ViewModel still reports older text.
        state.onValueChange(composing("n", 0), sent::add)
        state.onValueChange(composing("ni", 0), sent::add)
        state.onValueChange(composing("nih", 0), sent::add)
        state.sync("n")
        state.sync("ni")

        assertEquals("nih", state.value.text)
        assertEquals(TextRange(0, 3), state.value.composition)
        assertEquals(listOf("n", "ni", "nih"), sent)

        // Candidate committed: composition ends, text becomes the hanzi.
        state.onValueChange(TextFieldValue("你好", TextRange(2)), sent::add)
        state.sync("nih")
        state.sync("你好")
        assertEquals("你好", state.value.text)
    }

    @Test
    fun `conflated echoes are skipped`() {
        val state = ImeSafeText("")
        state.onValueChange(TextFieldValue("a"), {})
        state.onValueChange(TextFieldValue("ab"), {})
        state.onValueChange(TextFieldValue("abc"), {})
        state.sync("abc")
        assertEquals("abc", state.value.text)
    }

    @Test
    fun `a genuine external change is adopted with the cursor at the end`() {
        val state = ImeSafeText("draft")
        state.onValueChange(TextFieldValue("draft!"), {})
        state.sync("draft!")
        state.sync("")
        assertEquals(TextFieldValue("", TextRange(0)), state.value)
        state.sync("restored")
        assertEquals(TextFieldValue("restored", TextRange(8)), state.value)
    }

    @Test
    fun `selection-only changes are not emitted`() {
        val sent = mutableListOf<String>()
        val state = ImeSafeText("abc")
        state.onValueChange(TextFieldValue("abc", TextRange(1)), sent::add)
        assertEquals(emptyList(), sent)
        assertEquals(TextRange(1), state.value.selection)
    }
}
