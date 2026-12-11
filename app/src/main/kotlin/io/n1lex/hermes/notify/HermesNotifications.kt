package io.n1lex.hermes.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.n1lex.hermes.MainActivity
import io.n1lex.hermes.R

/** OS notifications for what the Webapp asks to show (turn done, approval needed, …). */
object HermesNotifications {
    const val CHANNEL_EVENTS = "events"
    const val CHANNEL_WORK = "work"

    const val EXTRA_NOTIFY_ID = "io.n1lex.hermes.NOTIFY_ID"
    const val EXTRA_SESSION_ID = "io.n1lex.hermes.SESSION_ID"
    const val EXTRA_OWNER = "io.n1lex.hermes.OWNER"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_EVENTS, "Ответы и подтверждения", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Hermes закончил ответ, ждёт подтверждения или ответа"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WORK, "Работа в фоне", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Держит соединение, пока Hermes отвечает и приложение свёрнуто"
                setShowBadge(false)
            }
        )
    }

    fun granted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** What `Notification.permission` reports to the page. */
    fun webPermission(context: Context, askedBefore: Boolean): String = when {
        granted(context) -> "granted"
        Build.VERSION.SDK_INT >= 33 && askedBefore -> "denied"
        Build.VERSION.SDK_INT < 33 -> "denied" // app notifications switched off in system settings
        else -> "default"
    }

    fun show(context: Context, pageId: String, title: String, body: String, tag: String, sessionId: String, ownerJson: String?) {
        if (!granted(context)) return
        ensureChannels(context)
        val key = tag.ifBlank { "hermes:$pageId:${System.nanoTime()}" }
        val requestCode = key.hashCode()
        val open = Intent(context, MainActivity::class.java).apply {
            action = "io.n1lex.hermes.NOTIFICATION_CLICK.$requestCode"
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_NOTIFY_ID, pageId)
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_OWNER, ownerJson)
        }
        val pi = PendingIntent.getActivity(
            context, requestCode, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(key, 0, n)
        } catch (_: SecurityException) {
            // permission revoked between the check and the post
        }
    }

    fun cancel(context: Context, tag: String) {
        if (tag.isNotBlank()) NotificationManagerCompat.from(context).cancel(tag, 0)
    }
}
