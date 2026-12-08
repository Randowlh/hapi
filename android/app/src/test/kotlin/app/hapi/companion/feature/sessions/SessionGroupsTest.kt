package app.hapi.companion.feature.sessions

import app.hapi.protocol.wire.HapiJson
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import kotlin.test.Test
import kotlin.test.assertEquals

/** Port of the web `layoutSessionGroups` rules (spawned sessions nest under their leader). */
class SessionGroupsTest {
    private fun s(id: String, leader: String? = null, globalPinned: Boolean = false) = SessionSummary(
        id = id, active = true, globalPinned = globalPinned,
        metadata = SessionSummaryMetadata(path = "/p", groupLeaderId = leader),
    )

    private val lead = s("L")
    private val m1 = s("m1", "L")
    private val m2 = s("m2", "L")
    private val solo = s("solo")

    @Test
    fun `members nest under their leader in list order`() {
        val all = listOf(m1, lead, solo, m2)
        val layout = SessionGroups.layout(all, all)
        assertEquals(listOf("L", "solo"), layout.topLevel.map { it.id })
        assertEquals(listOf("m1", "m2"), layout.membersByLeader.getValue("L").map { it.id })
    }

    @Test
    fun `a filtered-out leader still hosts its matching members, appended last`() {
        val layout = SessionGroups.layout(known = listOf(lead, m1, solo), visible = listOf(m1, solo))
        assertEquals(listOf("solo", "L"), layout.topLevel.map { it.id })
        assertEquals(listOf("m1"), layout.membersByLeader.getValue("L").map { it.id })
    }

    @Test
    fun `unknown, self, nested and globally pinned leaders leave the row ungrouped`() {
        val orphan = s("o", "gone")
        val self = s("self", "self")
        val nestedLeader = s("N", "L")          // a member acting as leader
        val nestedMember = s("n1", "N")
        val pinnedMember = s("p", "L", globalPinned = true)
        val all = listOf(lead, orphan, self, nestedLeader, nestedMember, pinnedMember)
        val layout = SessionGroups.layout(all, all)
        assertEquals(listOf("L", "o", "self", "n1", "p"), layout.topLevel.map { it.id })
        assertEquals(listOf("N"), layout.membersByLeader.getValue("L").map { it.id })
    }

    @Test
    fun `hub wire field groupLeaderId is parsed`() {
        val meta = HapiJson.decodeFromString<SessionSummaryMetadata>("""{"path":"/x","groupLeaderId":"abc"}""")
        assertEquals("abc", meta.groupLeaderId)
    }

    @Test
    fun `nested members cover the whole group with the same leader rules`() {
        val nestedLeader = s("N", "L")
        val nestedMember = s("n1", "N")
        val pinnedMember = s("p", "L", globalPinned = true)
        val groups = SessionGroups.nestedMembers(listOf(m1, lead, nestedLeader, nestedMember, pinnedMember, m2))
        assertEquals(mapOf("L" to listOf("m1", "N", "m2")), groups.mapValues { (_, v) -> v.map { it.id } })
    }

    @Test
    fun `fold overrides flip per leader`() {
        val folds = emptyList<String>().toggled("L", currentlyOpen = false)
        assertEquals(listOf("o:L"), folds)
        assertEquals(listOf("c:L"), folds.toggled("L", currentlyOpen = true))
    }
}
