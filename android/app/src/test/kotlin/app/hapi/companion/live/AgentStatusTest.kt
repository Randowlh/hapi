package app.hapi.companion.live

import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentStatusTest {
    private fun s(
        id: String, machine: String, active: Boolean = true, thinking: Boolean = false,
        pending: Int = 0, bg: Int = 0, at: Long = 0,
    ) = SessionSummary(
        id = id, active = active, thinking = thinking, activeAt = at, updatedAt = at,
        pendingRequestsCount = pending, backgroundTaskCount = bg,
        metadata = SessionSummaryMetadata(name = "title-$id", path = "/p/$id", machineId = machine),
    )

    private fun status(vararg sessions: SessionSummary) = AgentStatus.from(
        sessions.toList(),
        machineLabel = { mapOf("m1" to "老 Mac", "m2" to "4U 测试机")[it] ?: "?" },
        title = { it.metadata!!.name!! },
    )

    @Test
    fun `counts running agents only and ignores pending requests`() {
        val st = status(
            s("a", "m1", thinking = true, at = 10),
            s("b", "m2", thinking = true, at = 30),
            s("c", "m2", bg = 1, at = 5),                 // background task counts as running
            s("d", "m1", pending = 2, at = 99),            // only waiting: not shown
            s("e", "m1", at = 50),                         // online but idle
            s("f", "m1", active = false, thinking = true), // stale: process gone
        )
        assertEquals(3, st.running)
        assertEquals(5, st.online)
        assertEquals(listOf("4U 测试机" to 2, "老 Mac" to 1), st.runningByMachine)
        assertEquals("b", st.topSessionId)
        assertEquals("title-b", st.topSessionTitle)
        assertTrue(st.shouldShow)
    }

    @Test
    fun `sessions that are only waiting on the user do not show the pill`() {
        assertFalse(status(s("d", "m1", pending = 5)).shouldShow)
    }

    @Test
    fun `idle hub hides the live status`() {
        val st = status(s("e", "m1"), s("f", "m2", active = false))
        assertEquals(0, st.running)
        assertFalse(st.shouldShow)
        assertFalse(AgentStatus.EMPTY.shouldShow)
    }
}
