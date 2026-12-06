package app.hapi.companion.ui.adaptive

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdaptiveLayoutTest {

    @Test
    fun `phones and folded outer screens stay single pane`() {
        assertFalse(useTwoPane(enabled = true, windowWidth = 360.dp))
        assertFalse(useTwoPane(enabled = true, windowWidth = 599.dp))
    }

    @Test
    fun `unfolded foldables and tablets split unless the user turned it off`() {
        assertTrue(useTwoPane(enabled = true, windowWidth = 600.dp))
        assertTrue(useTwoPane(enabled = true, windowWidth = 673.dp))
        assertTrue(useTwoPane(enabled = true, windowWidth = 1280.dp))
        assertFalse(useTwoPane(enabled = false, windowWidth = 1280.dp))
    }

    @Test
    fun `list pane width is proportional but clamped`() {
        assertEquals(280.dp, listPaneWidth(600.dp))
        assertEquals(304f, listPaneWidth(800.dp).value, absoluteTolerance = 0.01f)
        assertEquals(380.dp, listPaneWidth(1280.dp))
    }
}
