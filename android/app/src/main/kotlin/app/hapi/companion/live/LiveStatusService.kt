package app.hapi.companion.live

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.hapi.companion.HapiApp
import app.hapi.companion.MainActivity
import app.hapi.companion.R
import app.hapi.companion.fcm.PushNotifications

/**
 * The live agent-status notification. On Android 16+ it is requested as a
 * *promoted ongoing* notification ("Live Updates"), which ColorOS 16+ shows in
 * 流体云 (the pill around the camera) with [chipText] as the short text; on
 * older systems it is a normal ongoing notification.
 */
object LiveStatusNotification {
    const val CHANNEL_ID = "agent_live_status"
    const val NOTIFICATION_ID = 0x4A51

    /** `Notification.EXTRA_REQUEST_PROMOTED_ONGOING` (API 36). */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        // Promoted notifications must not use a MIN-importance channel.
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.live_status_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.live_status_channel_description)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    /** Pill text: the running count, as chosen by the user. */
    fun chipText(context: Context, status: AgentStatus): String =
        context.getString(R.string.live_status_chip_running, status.running)

    fun title(context: Context, status: AgentStatus): String =
        context.getString(R.string.live_status_title_running, status.running)

    fun detail(context: Context, status: AgentStatus): String = buildList {
        status.topSessionTitle?.let { add(it) }
        if (status.runningByMachine.isNotEmpty()) {
            add(status.runningByMachine.joinToString(" · ") { (machine, n) -> "$machine $n" })
        }
    }.joinToString("\n").ifEmpty { context.getString(R.string.live_status_title_running, status.running) }

    fun build(context: Context, status: AgentStatus): Notification {
        val target = status.topSessionId
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (target != null) {
                action = PushNotifications.ACTION_OPEN_SESSION
                putExtra(PushNotifications.EXTRA_SESSION_ID, target)
            }
        }
        val content = PendingIntent.getActivity(
            context, NOTIFICATION_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val detail = detail(context, status)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hapi)
            .setContentTitle(title(context, status))
            .setContentText(detail.lineSequence().first())
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setContentIntent(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColorized(false)
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setShortCriticalText(chipText(context, status))
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }
        return builder.build()
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
}

/**
 * Keeps the hub connection alive while agents are running so the live status
 * stays current with the app in the background. Started by
 * [LiveStatusController] only when [AgentStatus.shouldShow]; it stops itself as
 * soon as nothing is running (the user's "only while agents run" choice).
 */
class LiveStatusService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as HapiApp).appGraph.liveStatus
        val status = controller.status.value
        if (intent?.action == ACTION_STOP || !status.shouldShow) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        LiveStatusNotification.ensureChannel(this)
        val notification = LiveStatusNotification.build(this, status)
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                LiveStatusNotification.NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!started) {
            // Background-start restrictions or a revoked permission: give up
            // quietly; the app still works without the live status.
            stopSelf()
            return START_NOT_STICKY
        }
        controller.onServiceRunning(true)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as HapiApp).appGraph.liveStatus.onServiceRunning(false)
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    companion object {
        const val ACTION_STOP = "app.hapi.companion.live.STOP"
    }
}
