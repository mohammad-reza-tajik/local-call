package com.localcall.service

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
import com.localcall.R
import com.localcall.ui.MainActivity

/**
 * Foreground service that keeps the microphone and network alive while a call is going on and the
 * app is in the background. All call logic lives in [com.localcall.call.CallEngine].
 */
class CallService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val call = intent?.getBooleanExtra(EXTRA_CALL, true) != false
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val type = if (call) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                startForeground(NOTIFICATION_ID, buildNotification(call), type)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification(call))
            }
        } catch (notAllowed: RuntimeException) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(call: Boolean): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        builder.setSmallIcon(R.drawable.ic_call)
            .setContentTitle(getString(if (call) R.string.service_notification_title else R.string.transfer_title))
            .setContentText(getString(if (call) R.string.service_notification_text else R.string.transfer_text))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= 21) builder.setCategory(Notification.CATEGORY_CALL)
        return if (Build.VERSION.SDK_INT >= 16) builder.build() else builder.getNotification()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= 23) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(this, 0, intent, flags)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, getString(R.string.service_channel_name), NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    companion object {
        private const val EXTRA_CALL = "call"
        private const val CHANNEL_ID = "call"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context, call: Boolean) {
            val intent = Intent(context, CallService::class.java).putExtra(EXTRA_CALL, call)
            try {
                if (call && Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (notAllowed: RuntimeException) {
                // The call still works while the app is on screen; only background keep-alive is lost.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CallService::class.java))
        }
    }
}
