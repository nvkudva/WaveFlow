package com.waveflow.app.overlay

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.waveflow.app.FlowStateBus
import com.waveflow.app.WaveFlowApp

/**
 * Handles swipe-to-dismiss on the persistent WaveFlow notification.
 * Using a BroadcastReceiver avoids Android 12+ background startService restrictions
 * when WaveFlow is dismissed while the user is in another app.
 */
class NotificationQuitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        (appContext as? WaveFlowApp)?.flowPrefs?.pillUserStopped = true
        FlowStateBus.requestQuit()
        appContext.stopService(Intent(appContext, FloatingPillService::class.java))
        val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        mgr?.cancel(PillNotificationBuilder.NOTIFICATION_ID)
        Toast.makeText(appContext, "WaveFlow stopped", Toast.LENGTH_SHORT).show()
    }
}
