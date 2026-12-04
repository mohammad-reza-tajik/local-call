package com.localcall.audio

import android.content.Context
import android.media.AudioManager

/** Puts the phone into call audio mode and switches between earpiece and loudspeaker. */
class AudioRouter(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun enterCallMode(speakerOn: Boolean) {
        audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION)
        audioManager.setSpeakerphoneOn(speakerOn)
    }

    fun setSpeaker(on: Boolean) {
        audioManager.setSpeakerphoneOn(on)
    }

    fun exitCallMode() {
        audioManager.setSpeakerphoneOn(false)
        audioManager.setMode(AudioManager.MODE_NORMAL)
    }
}
