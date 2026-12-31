package app.tubestream.extension.pencari

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Keeps the built-in PencariMovie server running while something outside this app's player
 * reads from it: an external player or Android's downloader. Stops itself when neither needs it.
 */
class PencariKeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var holdUntil = 0L

    private val tick = object : Runnable {
        override fun run() {
            val port = PencariMovieModule.currentPort()
            val needed = port > 0 &&
                (SystemClock.elapsedRealtime() < holdUntil || hasActiveDownload(port))
            if (!needed) {
                stopSelf()
                return
            }
            PencariMovieModule.touchActivity(this@PencariKeepAliveService)
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not run in the foreground", t)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null || intent.action == ACTION_STOP) {
            PencariMovieModule.stopServerAsync()
            stopSelf()
            return START_NOT_STICKY
        }
        val hold = intent.getLongExtra(EXTRA_HOLD_MS, 0L)
        holdUntil = maxOf(holdUntil, SystemClock.elapsedRealtime() + hold)
        handler.removeCallbacks(tick)
        // A download was just queued; give the downloader a moment to list it
        handler.postDelayed(tick, TICK_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun hasActiveDownload(port: Int): Boolean = runCatching {
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED
        )
        manager.query(query).use { cursor ->
            val column = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)
            var found = false
            while (!found && cursor.moveToNext()) {
                found = cursor.getString(column).orEmpty().startsWith("http://127.0.0.1:$port/")
            }
            found
        }
    }.getOrDefault(false)

    private fun notification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "PencariMovie server", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, PencariKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("PencariMovie server is running")
            .setContentText("For your download or external player")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "PencariKeepAlive"
        private const val CHANNEL_ID = "pencarimovie_server"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "app.tubestream.pencari.STOP"
        private const val EXTRA_HOLD_MS = "hold_ms"
        private const val TICK_MS = 30_000L

        fun start(context: Context, holdMs: Long) {
            val intent = Intent(context, PencariKeepAliveService::class.java).putExtra(EXTRA_HOLD_MS, holdMs)
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.w(TAG, "Could not start", it) }
        }
    }
}
