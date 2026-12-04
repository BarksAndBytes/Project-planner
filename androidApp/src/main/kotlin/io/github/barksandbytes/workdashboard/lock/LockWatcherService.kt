package io.github.barksandbytes.workdashboard.lock

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.barksandbytes.workdashboard.MainActivity
import io.github.barksandbytes.workdashboard.WorkDashboardApp

/**
 * Watches the screen turning off and on (only a running service can receive those) and, when the
 * phone is locked and [LockGate] allows it, puts Quick log over the lock screen. Based on the
 * lock-PoC's watcher.
 */
class LockWatcherService : Service() {
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }

    private fun config() = (application as WorkDashboardApp).services.store.local.lockScreen

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val cfg = config()
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (LockGate.check(this@LockWatcherService, cfg).show) show()
                    // Freshen what the next check uses.
                    if (cfg.mode == "place") LockGate.refreshLocation(this@LockWatcherService)
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (cfg.mode == "wifi") LockGate.refreshWifi(this@LockWatcherService)
                    if (keyguard.isKeyguardLocked && LockGate.check(this@LockWatcherService, cfg).show) show()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        registerReceiver(screenReceiver, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (config().mode == "off") stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(screenReceiver)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun show() {
        runCatching {
            // Allowed from the background because the app holds "Display over other apps"
            // (and, on HyperOS, "Display pop-up windows while running in the background").
            startActivity(Intent(this, LockQuickLogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        }
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Quick log on the lock screen", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Quick log on the lock screen is on")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIF_ID, n)
    }

    companion object {
        private const val CHANNEL = "lock-quick-log"
        private const val NOTIF_ID = 7

        /** Starts or stops the watcher to match the setting. */
        fun sync(context: Context) {
            val mode = (context.applicationContext as WorkDashboardApp).services.store.local.lockScreen.mode
            val i = Intent(context, LockWatcherService::class.java)
            if (mode == "off") context.stopService(i) else runCatching { context.startForegroundService(i) }
        }
    }
}

/** Restarts the watcher after a reboot or an app update, if it's on. */
class LockBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LockWatcherService.sync(context)
}
