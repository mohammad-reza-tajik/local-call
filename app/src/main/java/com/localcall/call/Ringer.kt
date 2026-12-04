package com.localcall.call

import android.content.Context
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Vibrator

/** Rings and vibrates while a call is waiting to be answered. */
@Suppress("DEPRECATION")
internal class Ringer(context: Context) {

    private val context: Context = context.applicationContext
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    fun start() {
        stop()
        try {
            val tone = RingtoneManager.getRingtone(
                context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            )
            ringtone = tone
            if (tone != null) {
                if (Build.VERSION.SDK_INT >= 28) tone.setLooping(true)
                tone.play()
            }
        } catch (ignored: RuntimeException) {
            // No ringtone available; vibration below still alerts the user.
        }
        val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator?
        vibrator = v
        if (v != null && v.hasVibrator()) v.vibrate(VIBRATION_PATTERN, 0)
    }

    fun stop() {
        ringtone?.stop()
        ringtone = null
        vibrator?.cancel()
        vibrator = null
    }

    private companion object {
        val VIBRATION_PATTERN = longArrayOf(0, 800, 1000)
    }
}
