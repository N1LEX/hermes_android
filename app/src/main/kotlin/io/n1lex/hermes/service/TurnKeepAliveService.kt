package io.n1lex.hermes.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.n1lex.hermes.R
import io.n1lex.hermes.notify.HermesNotifications

/**
 * Keeps the app process (and with it the WebView's socket to the gateway) alive while a Hermes turn
 * runs and the app is in the background, so the Webapp can raise its "done / needs approval"
 * notification. Started from [io.n1lex.hermes.MainActivity.onPause] only while a turn is running,
 * stopped when the turn ends, the app comes back, or after [MAX_RUN_MS].
 * The gateway keeps the turn either way; this only keeps the client listening.
 */
class TurnKeepAliveService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val stopper = Runnable { stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        HermesNotifications.ensureChannels(this)
        val notification = NotificationCompat.Builder(this, HermesNotifications.CHANNEL_WORK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Hermes отвечает…")
            .setContentText("Пришлю уведомление, когда закончит")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    this, 1, Intent(this, io.n1lex.hermes.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: Exception) {
            // Not allowed to go foreground now (background start restrictions): nothing to keep.
            stopSelf()
            return START_NOT_STICKY
        }
        // Every start, including a stop request, goes foreground first: a service started with
        // startForegroundService() that stops before startForeground() crashes the app.
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(stopper)
        handler.postDelayed(stopper, MAX_RUN_MS)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        requested = false
        handler.removeCallbacks(stopper)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 42
        /** A turn that runs longer than this is left to the gateway; Telegram still delivers its end. */
        private const val MAX_RUN_MS = 30L * 60 * 1000

        private const val ACTION_STOP = "io.n1lex.hermes.KEEPALIVE_STOP"

        /** Set from start() until the service is destroyed; a stop goes through onStartCommand. */
        @Volatile private var requested = false

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TurnKeepAliveService::class.java))
                requested = true
            } catch (_: Exception) {
                // ForegroundServiceStartNotAllowedException and friends: keep-alive is best effort.
            }
        }

        /** Never stopService() directly: a stop that overtakes the pending start would crash. */
        fun stop(context: Context) {
            if (!requested) return
            try {
                context.startForegroundService(Intent(context, TurnKeepAliveService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {
                context.stopService(Intent(context, TurnKeepAliveService::class.java))
            }
        }
    }
}
