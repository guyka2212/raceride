package com.raceride.app.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.raceride.app.MainActivity
import com.raceride.app.R
import com.raceride.app.data.prefs.AppPrefs
import org.koin.android.ext.android.inject

/**
 * Keeps the sync server running while the app is in the background ("Keep sync on"). Android shows a
 * notification for as long as it runs. Note: Android 15+ limits data-sync services to about 6 hours a
 * day; after that the system stops it and sync works again once the Sync screen is opened.
 */
class SyncService : Service() {
    private val manager: SyncManager by inject()
    private val prefs: AppPrefs by inject()
    private var holding = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            manager.setKeepOn(false)
            return stopNow()
        }
        if (!prefs.syncKeepOn) return stopNow()
        val ok = runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        }.isSuccess
        if (!ok) return stopNow() // e.g. started from the background, or the daily limit was reached
        if (!holding) { holding = true; manager.acquire(SyncManager.HOLDER_SERVICE) }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+: the daily data-sync allowance is used up.
        stopNow()
    }

    override fun onDestroy() {
        if (holding) manager.release(SyncManager.HOLDER_SERVICE)
        holding = false
        super.onDestroy()
    }

    private fun stopNow(): Int {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 11, Intent(this, SyncService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle("Sync is on")
            .setContentText("Paired computers can download your sessions.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, "Turn off", stop)
            .build()
    }

    companion object {
        private const val ACTION_STOP = "com.raceride.action.SYNC_STOP"
        private const val CHANNEL_ID = "sync"
        private const val NOTIFICATION_ID = 43

        fun start(context: Context) = runCatching {
            ContextCompat.startForegroundService(context, Intent(context, SyncService::class.java))
        }

        fun stop(context: Context) = context.stopService(Intent(context, SyncService::class.java))

        fun createChannel(context: Context) {
            val ch = NotificationChannel(CHANNEL_ID, "Sync with computer", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while computers can download sessions in the background"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }
}
