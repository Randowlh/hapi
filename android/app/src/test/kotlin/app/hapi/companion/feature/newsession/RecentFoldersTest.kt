package app.hapi.companion.feature.newsession

import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import app.hapi.protocol.wire.WorktreeMetadata
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Recent" folders on the new-session form: device LRU first, then the hub's session folders. */
class RecentFoldersTest {

    private fun session(id: String, path: String, machine: String, updatedAt: Long, worktreeBase: String? = null) =
        SessionSummary(
            id = id,
            active = false,
            updatedAt = updatedAt,
            metadata = SessionSummaryMetadata(
                path = path,
                machineId = machine,
                worktree = worktreeBase?.let { WorktreeMetadata(basePath = it, branch = "b", name = "n") },
            ),
        )

    private val sessions = listOf(
        session("a", "/Users/randow/hapi 应用开发", "mac", updatedAt = 300),
        session("b", "/Users/randow/转写 app", "mac", updatedAt = 900),
        session("c", "/home/randow/DAG论文", "4u", updatedAt = 999),
        session("d", "/Users/randow/hapi 应用开发", "mac", updatedAt = 100),
        session("e", "/Users/randow/wt/feature-x", "mac", updatedAt = 500, worktreeBase = "/Users/randow/repo"),
    )

    @Test
    fun `fresh install still offers the machine's session folders, newest first`() {
        assertEquals(
            listOf(
                "/Users/randow/转写 app",
                "/Users/randow/wt/feature-x",
                "/Users/randow/repo",
                "/Users/randow/hapi 应用开发",
            ),
            NewSessionLogic.recentFolders(local = emptyList(), sessions = sessions, machineId = "mac"),
        )
    }

    @Test
    fun `folders spawned from this device lead and are not repeated`() {
        assertEquals(
            listOf("/Users/randow/hapi 应用开发", "/tmp/scratch", "/Users/randow/转写 app"),
            NewSessionLogic.recentFolders(
                local = listOf("/Users/randow/hapi 应用开发", "/tmp/scratch"),
                sessions = sessions,
                machineId = "mac",
                cap = 3,
            ),
        )
    }

    @Test
    fun `other machines and a missing machine contribute nothing`() {
        assertEquals(listOf("/home/randow/DAG论文"), NewSessionLogic.recentFolders(emptyList(), sessions, "4u"))
        assertEquals(listOf("/x"), NewSessionLogic.recentFolders(listOf("/x"), sessions, null))
    }
}
