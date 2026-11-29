package com.localcall.audio;

import android.content.Context;
import android.media.AudioManager;

/** Puts the phone into call audio mode and switches between earpiece and loudspeaker. */
public final class AudioRouter {

    private final AudioManager audioManager;

    public AudioRouter(Context context) {
        audioManager = (AudioManager) context.getApplicationContext()
                .getSystemService(Context.AUDIO_SERVICE);
    }

    public void enterCallMode(boolean speakerOn) {
        audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        audioManager.setSpeakerphoneOn(speakerOn);
    }

    public void setSpeaker(boolean on) {
        audioManager.setSpeakerphoneOn(on);
    }

    public void exitCallMode() {
        audioManager.setSpeakerphoneOn(false);
        audioManager.setMode(AudioManager.MODE_NORMAL);
    }
}
