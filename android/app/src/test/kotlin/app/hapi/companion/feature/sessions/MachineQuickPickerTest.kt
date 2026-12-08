package app.hapi.companion.feature.sessions

import kotlin.test.Test
import kotlin.test.assertEquals

class MachineQuickPickerTest {
    @Test
    fun `busiest machines first, ties by name, unknown machine last`() {
        val filters = listOf(
            MachineFilterUi("a", "4U 测试机", 121),
            MachineFilterUi(UNKNOWN_MACHINE_ID, "?", 500),
            MachineFilterUi("b", "老 Mac", 105),
            MachineFilterUi("c", "4U 演示机", 318),
            MachineFilterUi("d", "Lenovo", 1),
            MachineFilterUi("e", "GCP Oregon", 1),
        )
        assertEquals(
            listOf("c", "a", "b", "e", "d", UNKNOWN_MACHINE_ID),
            quickPickerOrder(filters).map { it.id },
        )
    }
}
