package com.localcall.call;

import android.content.Context;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Vibrator;

/** Rings and vibrates while a call is waiting to be answered. */
final class Ringer {

    private static final long[] VIBRATION_PATTERN = {0, 800, 1000};

    private final Context context;
    private Ringtone ringtone;
    private Vibrator vibrator;

    Ringer(Context context) {
        this.context = context.getApplicationContext();
    }

    void start() {
        stop();
        try {
            ringtone = RingtoneManager.getRingtone(context,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= 28) ringtone.setLooping(true);
                ringtone.play();
            }
        } catch (RuntimeException ignored) {
            // No ringtone available; vibration below still alerts the user.
        }
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VIBRATION_PATTERN, 0);
        }
    }

    void stop() {
        if (ringtone != null) {
            ringtone.stop();
            ringtone = null;
        }
        if (vibrator != null) {
            vibrator.cancel();
            vibrator = null;
        }
    }
}
