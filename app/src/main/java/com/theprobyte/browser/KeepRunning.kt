package com.theprobyte.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.webkit.WebView

/**
 * Keep running (hold the address): a page making something (a picture or a video) carries on while you're on another
 * tab or in another app. Its page isn't paused when it's out of sight and its renderer stays important; while Kite
 * is in the background with one of these, a quiet notification keeps Kite going (Android would stop it otherwise)
 * and says which, with Stop. Memory only: after a restart no tab keeps running.
 */
object KeepRunning {
    fun any() = Tabs.all.any { it.keepRunning && it.web != null }

    fun set(t: Tab, on: Boolean, shown: WebView?) {
        t.keepRunning = on
        val w = t.web ?: return
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, !on)
        if (!on && w !== shown) w.onPause()
    }

    /** Kite going to the background: the notification, if a tab is to keep running. */
    fun away(ctx: Context) {
        if (!any()) return
        try { ctx.startForegroundService(Intent(ctx, RunningService::class.java)) } catch (_: Exception) {}
    }

    /** Back in Kite (or nothing left to keep running): the notification goes. */
    fun back(ctx: Context) {
        ctx.stopService(Intent(ctx, RunningService::class.java))
    }

    /** Stop, from the notification: every tab rests again. */
    fun stopAll(ctx: Context) {
        for (t in Tabs.all) if (t.keepRunning) set(t, false, null)
        back(ctx)
    }
}

class RunningService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { KeepRunning.stopAll(this); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tabs kept running", NotificationManager.IMPORTANCE_LOW).apply {
                description = "While a tab you asked to keep running carries on in the background"
                setShowBadge(false)
            })
        val kept = Tabs.all.filter { it.keepRunning && it.web != null }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, RunningService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // A private tab is named only as a private tab.
        val what = if (kept.isEmpty()) "a tab" else if (kept.size == 1) (if (kept[0].isPrivate) "a private tab" else kept[0].name) else "${kept.size} tabs"
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("Keeping $what running")
            .setContentText("Until you're back in Kite, or Stop")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        // Started as a foreground service, it must say so first, even with nothing left to keep running.
        try { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) } catch (_: Exception) { stopSelf() }
        if (kept.isEmpty()) stopSelf()
        return START_NOT_STICKY
    }

    private companion object {
        const val CHANNEL = "running"
        const val STOP = "com.theprobyte.browser.STOP_RUNNING"
        const val ID = 7
    }
}
