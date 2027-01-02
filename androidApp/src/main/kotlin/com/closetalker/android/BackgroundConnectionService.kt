package com.closetalker.android

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat

/**
 * Keeps Bluetooth and the chat running while the screen is off or another app is open.
 * It only runs while the user has "Stay reachable in the background" turned on.
 */
class BackgroundConnectionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = BackgroundMode(applicationContext)
        if (intent?.action == ACTION_TURN_OFF) mode.enabled = false
        if (!mode.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }

        val controller = AppHost.controller(this)
        val started = runCatching {
            AppNotifications.createChannels(this)
            ServiceCompat.startForeground(
                this,
                AppNotifications.CONNECTION_ID,
                AppNotifications.connection(this, controller.radioProblem()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        }.isSuccess
        if (!started) {
            // Bluetooth permission is missing, or Android won't allow a start from the background.
            stopSelf()
            return START_NOT_STICKY
        }

        if (!running) {
            running = true
            controller.onRadioProblemChanged = { AppNotifications.updateConnection(this, it) }
            controller.setBackgroundEnabled(true)
        } else if (intent?.action == ACTION_REFRESH) {
            controller.refreshInBackground()
        }
        scheduleRefresh()
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(AlarmManager::class.java).cancel(refreshIntent())
        if (running) {
            running = false
            AppHost.controllerIfCreated()?.apply {
                onRadioProblemChanged = null
                setBackgroundEnabled(false)
            }
        }
        super.onDestroy()
    }

    /** In-app timers pause while the phone sleeps, and Android slows a scan left running for long. */
    private fun scheduleRefresh() {
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + REFRESH_MS,
            refreshIntent(),
        )
    }

    private fun refreshIntent(): PendingIntent =
        PendingIntent.getService(this, 0, intent(this, ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACTION_TURN_OFF = "com.closetalker.android.TURN_OFF_BACKGROUND"
        private const val ACTION_REFRESH = "com.closetalker.android.REFRESH_BACKGROUND"
        private const val REFRESH_MS = 15 * 60_000L

        private var running = false

        fun intent(context: Context, action: String? = null): Intent =
            Intent(context, BackgroundConnectionService::class.java).setAction(action)

        /** Call while the app is on screen; Android blocks most starts from the background. */
        fun start(context: Context) {
            runCatching { context.startService(intent(context)) }
        }

        fun stop(context: Context) {
            context.stopService(intent(context))
        }
    }
}
