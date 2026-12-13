package cord.kasane.music.connect

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import cord.kasane.music.R

/**
 * Keeps the Connect peer (mDNS server + sessions) alive while the app is backgrounded:
 * without a foreground service Android can kill the process or suspend its network access,
 * and the device silently vanishes from the LAN. Shows a quiet, minimal-priority
 * notification as required by the platform.
 */
class ConnectForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Kasane Connect", NotificationManager.IMPORTANCE_MIN))
        val openApp = PendingIntent.getActivity(this, 0,
            Intent(this, cord.kasane.music.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_connect)
            .setContentTitle("Kasane Connect")
            .setContentText("Available for playback control on this network")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setSilent(true)
            .build()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            // KI-75: Android 12+ refuses a dataSync foreground service started (or sticky-
            // restarted) from the background once the type's daily time budget is exhausted —
            // ForegroundServiceStartNotAllowedException on the main thread killed the process
            // about once an hour. Degrade instead of crashing: drop to a plain background
            // service (the system may suspend it, but the app survives) and let the next
            // foreground launch re-establish the foreground state.
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 gives dataSync services only seconds to stop after exhausting their budget.
        stopSelf()
    }

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "kasane_connect"
        const val NOTIFICATION_ID = 41
    }
}
