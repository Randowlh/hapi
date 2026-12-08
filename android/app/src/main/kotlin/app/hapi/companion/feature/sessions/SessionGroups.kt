package app.hapi.companion.feature.sessions

import app.hapi.protocol.wire.SessionSummary

/**
 * Session groups, a port of the web `layoutSessionGroups` (`web/src/lib/sessionGroups.ts`):
 * two levels — a leader and the sessions it spawned (`metadata.groupLeaderId`,
 * written by the hub). The list nests members under their leader instead of
 * showing them as rows of their own.
 */
object SessionGroups {

    data class Layout(
        /** Ungrouped sessions and leaders, in [visible] order; leaders that were filtered out but have matching members come last. */
        val topLevel: List<SessionSummary>,
        /** Members to nest under each leader id, in [visible] order. */
        val membersByLeader: Map<String, List<SessionSummary>>,
    )

    /**
     * @param known every session the list may show, before search and filters
     * @param visible the sessions that passed the current filters, in list order
     */
    fun layout(known: List<SessionSummary>, visible: List<SessionSummary>): Layout {
        val knownById = known.associateBy { it.id }
        val visibleIds = visible.mapTo(HashSet()) { it.id }
        val topLevel = ArrayList<SessionSummary>()
        val members = LinkedHashMap<String, MutableList<SessionSummary>>()
        val containers = ArrayList<SessionSummary>()
        for (session in visible) {
            val leader = resolveLeader(session, knownById)
            if (leader == null) {
                topLevel += session
                continue
            }
            val list = members[leader.id]
            if (list != null) {
                list += session
                continue
            }
            members[leader.id] = mutableListOf(session)
            // A matching member keeps its filtered-out leader as the row it nests under.
            if (leader.id !in visibleIds) containers += leader
        }
        return Layout(topLevel + containers, members)
    }

    /**
     * Each leader's whole group as the list nests it (same leader rules as
     * [layout]), in [known] order. Lets a visible leader unfold members that
     * the machine / status / date filters hide — spawned agents often run on
     * another machine than their leader.
     */
    fun nestedMembers(known: List<SessionSummary>): Map<String, List<SessionSummary>> {
        val knownById = known.associateBy { it.id }
        val out = LinkedHashMap<String, MutableList<SessionSummary>>()
        for (session in known) {
            val leader = resolveLeader(session, knownById) ?: continue
            out.getOrPut(leader.id) { mutableListOf() } += session
        }
        return out
    }

    /** Every member of every leader, whatever the list currently shows. */
    fun allMembers(sessions: List<SessionSummary>): Map<String, List<SessionSummary>> =
        sessions.filter { val leader = it.metadata?.groupLeaderId; leader != null && leader != it.id }
            .groupBy { it.metadata!!.groupLeaderId!! }

    private fun resolveLeader(session: SessionSummary, knownById: Map<String, SessionSummary>): SessionSummary? {
        // A globally pinned member stays in the pinned section where it was put.
        if (session.globalPinned == true) return null
        val leaderId = session.metadata?.groupLeaderId
        if (leaderId == null || leaderId == session.id) return null
        val leader = knownById[leaderId] ?: return null
        // A leader that is itself a member would hide its own members, so it does not count.
        if (leader.metadata?.groupLeaderId != null) return null
        return leader
    }

    /** "Working" like the live status: mid-turn, background tasks or a running job. */
    fun isWorking(session: SessionSummary): Boolean =
        session.active && (session.thinking || session.backgroundTaskCount > 0 || session.runningAttachedJob != null)
}
