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
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL_ID = "kasane_connect"
        const val NOTIFICATION_ID = 41
    }
}
