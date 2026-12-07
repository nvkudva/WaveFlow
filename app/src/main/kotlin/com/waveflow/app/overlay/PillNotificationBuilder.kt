package com.waveflow.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.waveflow.app.MainActivity
import com.waveflow.app.R

/** Builds and manages the persistent foreground notification for [FloatingPillService]. */
object PillNotificationBuilder {

    const val CHANNEL_ID = "waveflow_pill_channel"
    const val NOTIFICATION_ID = 4201

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_pill),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    fun build(
        context: Context,
        listening: Boolean,
        autoListenOn: Boolean,
        isPillManuallyHidden: Boolean,
        lastTranscript: String?,
        downloadSummary: String? = null,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val quitIntent = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, NotificationQuitReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val autoListenIntent = serviceIntent(context, 2, FloatingPillService.ACTION_TOGGLE_AUTO_LISTEN)
        val togglePillIntent = serviceIntent(context, 3, FloatingPillService.ACTION_TOGGLE_PILL_VISIBILITY)
        val copyLastIntent = serviceIntent(context, 4, FloatingPillService.ACTION_COPY_LAST)

        val autoListenLabel = if (autoListenOn) "Auto: ON" else "Auto: OFF"
        val pillToggleLabel = if (isPillManuallyHidden) "Show Pill" else "Hide Pill"
        val contentText = when {
            downloadSummary != null -> downloadSummary
            isPillManuallyHidden -> "Pill hidden • Swipe away to quit"
            lastTranscript != null -> "Last: ${lastTranscript.take(60)}"
            autoListenOn -> "Auto Listen ON • Swipe away to quit"
            else -> "Swipe away to quit WaveFlow"
        }

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_waveflow)
            .setContentTitle(
                context.getString(
                    if (listening) R.string.notification_pill_listening else R.string.notification_pill_title,
                ),
            )
            .setContentText(contentText)
            .setOngoing(false)
            .setDeleteIntent(quitIntent)
            .setContentIntent(openIntent)
            .addAction(0, autoListenLabel, autoListenIntent)
            .addAction(0, pillToggleLabel, togglePillIntent)
            .addAction(0, "Copy Last", copyLastIntent)
            .build()
    }

    private fun serviceIntent(context: Context, requestCode: Int, action: String): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            Intent(context, FloatingPillService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
