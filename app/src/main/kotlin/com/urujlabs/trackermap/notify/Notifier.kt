package com.urujlabs.trackermap.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.urujlabs.trackermap.MainActivity
import com.urujlabs.trackermap.R
import com.urujlabs.trackermap.TrackerMapApp
import com.urujlabs.trackermap.core.model.Alert
import com.urujlabs.trackermap.core.model.AlertAction
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.vpn.TrackerVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Three channels: the quiet "VPN on" status, ordinary alerts, and urgent safety alerts. */
class Notifier(private val context: Context) {
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun createChannels() {
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Monitoring status", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shows that Tracker Map is watching connections."; setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "New trackers after updates, night-time activity, data budgets."
        })
        nm.createNotificationChannel(NotificationChannel(CH_DANGER, "Safety alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Spyware, loan-app uploads and known bad servers."
        })
    }

    fun updateStatus(service: TrackerVpnService, text: String, sub: String?) {
        val n = statusNotification(service, text, sub)
        lastStatus = n
        nm.notify(STATUS_ID, n)
    }

    @Volatile private var lastStatus: android.app.Notification? = null

    /** Shows the status notification again, e.g. right after the person allows notifications, instead of up to 30 s later. */
    fun repostStatus() {
        val n = lastStatus ?: run {
            val t = TrackerMapApp.graph.live.snapshot.value.today
            statusNotification(context, "${t.connections} connections · ${t.trackers} to trackers", null)
        }
        runCatching { nm.notify(STATUS_ID, n) }
    }

    /** Forgets the status text once monitoring stops, so it isn't shown again by mistake. */
    fun forgetStatus() { lastStatus = null }

    /** Says that monitoring stopped without the person turning it off (e.g. another VPN took over). */
    fun postStopped(title: String, body: String) {
        val open = PendingIntent.getActivity(context, 7, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(STOPPED_ID, Notification.Builder(context, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFB02E.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build())
    }

    fun clearStopped() = nm.cancel(STOPPED_ID)

    /** Posts an alert. Each alert has its own id so several can show at once. */
    fun post(a: Alert, appLabel: String?) {
        val danger = a.severity == Severity.DANGER
        val open = PendingIntent.getActivity(
            context, a.key.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ALERT, a.key).putExtra(MainActivity.EXTRA_APP, a.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(context, if (danger) CH_DANGER else CH_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(if (danger) 0xFFFF3DA8.toInt() else 0xFFFFB02E.toInt())
            .setContentTitle(a.title)
            .setContentText(a.body)
            .setStyle(Notification.BigTextStyle().bigText(a.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(if (danger) Notification.CATEGORY_ALARM else Notification.CATEGORY_RECOMMENDATION)
        if (appLabel != null) b.setSubText(appLabel)
        if (a.packageName != null && AlertAction.BLOCK_APP in a.actions) {
            b.addAction(Notification.Action.Builder(null, "Block ${appLabel ?: "app"}", actionIntent(a, AlertActionReceiver.BLOCK)).build())
        }
        b.addAction(Notification.Action.Builder(null, "Ignore", actionIntent(a, AlertActionReceiver.IGNORE)).build())
        nm.notify(a.key.hashCode(), b.build())
    }

    private fun actionIntent(a: Alert, action: String) = PendingIntent.getBroadcast(
        context, (a.key + action).hashCode(),
        Intent(context, AlertActionReceiver::class.java).setAction(action).putExtra("key", a.key).putExtra("pkg", a.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CH_STATUS = "status"
        const val CH_ALERTS = "alerts"
        const val CH_DANGER = "danger"
        const val STATUS_ID = 1
        const val STOPPED_ID = 2

        /** How many times the status came back after being swiped away; read by the end-to-end tests. */
        @Volatile var repostedAfterSwipe = 0

        fun statusNotification(context: Context, text: String, sub: String?): Notification {
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(
                context, 1, Intent(context, TrackerVpnService::class.java).setAction(TrackerVpnService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Builder(context, CH_STATUS)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF2EE6F0.toInt())
                .setContentTitle("Tracker Map is watching")
                .setContentText(text)
                .apply { if (sub != null) setSubText(sub) }
                .setContentIntent(open)
                .setOngoing(true)
                // Android 14+ lets people swipe this away; while monitoring runs it comes straight back.
                .setDeleteIntent(PendingIntent.getBroadcast(context, 3, Intent(context, StatusDismissedReceiver::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setShowWhen(false)
                .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
                .build()
        }
    }
}

/** The "watching" notification was swiped away: show it again while monitoring is on, so it's never silently off. */
class StatusDismissedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (TrackerVpnService.isRunning()) {
            TrackerMapApp.graph.notifier.repostStatus()
            Notifier.repostedAfterSwipe++
        }
    }
}

/** Handles "Block" and "Ignore" pressed on an alert notification. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra("key") ?: return
        val pkg = intent.getStringExtra("pkg")
        val graph = TrackerMapApp.graph
        val pending = goAsync()
        graph.scope.launch(Dispatchers.IO) {
            try {
                if (intent.action == BLOCK && pkg != null) {
                    graph.db.addRule(Target.App(pkg), When.ALWAYS)
                    graph.notifyRulesChanged()
                }
                graph.db.dismissAlert(key)
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(key.hashCode())
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val BLOCK = "com.urujlabs.trackermap.alert.BLOCK"
        const val IGNORE = "com.urujlabs.trackermap.alert.IGNORE"
    }
}
