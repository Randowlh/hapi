package app.hapi.companion.live

import app.hapi.protocol.wire.SessionSummary

/**
 * What the live-status notification (ColorOS 流体云 / Android "Live Updates"
 * chip) shows. Built purely from the hub's session list so it is JVM-testable.
 *
 * - **running**: sessions whose agent is mid-turn (`thinking`) or doing
 *   background work (attached job / background tasks).
 * - **online**: agent processes alive on a runner (`active`), busy or idle.
 *
 * Pending permission/question requests are deliberately not counted: agents
 * (Codex especially) leave many that need no answer, and the user wants the
 * pill to mean only "agents working right now".
 */
data class AgentStatus(
    val running: Int,
    val online: Int,
    /** Running sessions per machine label, busiest first (for the expanded view). */
    val runningByMachine: List<Pair<String, Int>>,
    /** Most recently active running session: tap target and title. */
    val topSessionId: String?,
    val topSessionTitle: String?,
) {
    /** Show the live status only while an agent is actually working. */
    val shouldShow: Boolean get() = running > 0

    companion object {
        val EMPTY = AgentStatus(0, 0, emptyList(), null, null)

        fun from(
            sessions: List<SessionSummary>,
            machineLabel: (machineId: String?) -> String,
            title: (SessionSummary) -> String,
        ): AgentStatus {
            val alive = sessions.filter { it.active }
            fun isRunning(s: SessionSummary) =
                s.thinking || s.backgroundTaskCount > 0 || s.attachedJob != null
            val running = alive.filter(::isRunning)
            val byMachine = running
                .groupingBy { machineLabel(it.metadata?.machineId) }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key to it.value }
            val top = running.maxByOrNull { maxOf(it.activeAt, it.updatedAt) }
            return AgentStatus(
                running = running.size,
                online = alive.size,
                runningByMachine = byMachine,
                topSessionId = top?.id,
                topSessionTitle = top?.let(title),
            )
        }
    }
}
