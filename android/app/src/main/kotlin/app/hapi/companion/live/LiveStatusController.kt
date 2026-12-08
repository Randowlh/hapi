package app.hapi.companion.live

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.hapi.companion.di.HubGraph
import app.hapi.companion.feature.sessions.SessionListViewModel
import app.hapi.protocol.wire.Machine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Drives the live agent-status notification from the active hub's session
 * list. Policy (user choice): the notification — and the foreground service
 * that keeps the hub connection alive for it — exist only while at least one
 * agent is running or waiting on the user; when everything is idle both go
 * away and the app is back to its normal background behaviour.
 *
 * Android only lets apps start a foreground service while visible, so the
 * service is started from the foreground (or right when the app is brought
 * back); once running it keeps updating from the background.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LiveStatusController(
    private val context: Context,
    private val scope: CoroutineScope,
    activeHubGraph: StateFlow<HubGraph?>,
    enabled: Flow<Boolean>,
) {
    private val mutableStatus = MutableStateFlow(AgentStatus.EMPTY)
    val status: StateFlow<AgentStatus> = mutableStatus.asStateFlow()

    @Volatile private var appForeground = true
    @Volatile private var serviceRunning = false
    @Volatile private var isEnabled = true
    @Volatile private var keepAliveGraph: HubGraph? = null
    private val currentGraph = activeHubGraph

    init {
        scope.launch {
            combine(
                activeHubGraph.flatMapLatest { graph ->
                    if (graph == null) flowOf(AgentStatus.EMPTY)
                    else combine(graph.sessionStore.sessions, graph.machineStore.machines) { sessions, machines ->
                        val labels = machineLabels(machines)
                        AgentStatus.from(
                            sessions,
                            machineLabel = { id -> id?.let { labels[it] } ?: "?" },
                            title = SessionListViewModel::sessionTitle,
                        )
                    }
                },
                enabled,
            ) { status, on -> status to on }
                // `thinking` flips many times per turn; coalesce bursts.
                .debounce(400)
                .distinctUntilChanged()
                .collect { (status, on) ->
                    isEnabled = on
                    mutableStatus.value = status
                    reconcile()
                }
        }
        // A hub switch moves the keep-alive to the new graph.
        scope.launch { activeHubGraph.collect { applyKeepAlive() } }
    }

    /** Process foreground/background (from `AppGraph.setForeground`). */
    fun setAppForeground(foreground: Boolean) {
        appForeground = foreground
        reconcile()
    }

    /** Called by [LiveStatusService] when it actually starts / stops. */
    fun onServiceRunning(running: Boolean) {
        serviceRunning = running
        applyKeepAlive()
        if (running) reconcile()
    }

    private fun reconcile() {
        val status = mutableStatus.value
        val want = isEnabled && status.shouldShow && LiveStatusNotification.canPost(context)
        when {
            want && serviceRunning -> runCatching {
                LiveStatusNotification.ensureChannel(context)
                context.getSystemService(NotificationManager::class.java)
                    ?.notify(LiveStatusNotification.NOTIFICATION_ID, LiveStatusNotification.build(context, status))
            }
            want && appForeground -> runCatching {
                // Background-start restrictions throw here; retried on the
                // next foreground transition.
                ContextCompat.startForegroundService(context, Intent(context, LiveStatusService::class.java))
            }
            !want && serviceRunning -> runCatching {
                context.startService(
                    Intent(context, LiveStatusService::class.java).setAction(LiveStatusService.ACTION_STOP),
                )
            }.onFailure {
                context.getSystemService(NotificationManager::class.java)
                    ?.cancel(LiveStatusNotification.NOTIFICATION_ID)
            }
        }
    }

    private fun applyKeepAlive() {
        val graph = currentGraph.value
        val previous = keepAliveGraph
        if (previous != null && previous !== graph) previous.sseEngine.setKeepAlive(false)
        graph?.sseEngine?.setKeepAlive(serviceRunning)
        keepAliveGraph = graph
    }

    private fun machineLabels(machines: List<Machine>): Map<String, String> = machines.mapNotNull { machine ->
        val meta = machine.metadata ?: return@mapNotNull null
        val name = meta.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: meta.host.trim().takeIf { it.isNotEmpty() }
        name?.let { machine.id to it }
    }.toMap()
}
