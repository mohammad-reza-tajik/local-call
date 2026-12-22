@file:Suppress("DEPRECATION")

package com.localcall.ui

import android.Manifest
import android.app.Activity
import android.graphics.BitmapFactory
import android.hardware.Camera
import android.os.Build
import android.os.Process
import android.content.pm.PackageManager
import android.view.OrientationEventListener
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import com.localcall.R
import com.localcall.video.CameraCapture
import com.localcall.video.VideoLink

/** The video call screen. The camera runs only while the app is on screen during a video call. */
internal class VideoController(private val activity: Activity) : CameraCapture.Output {

    val root: View = activity.findViewById(R.id.screen_video)
    val badge: TextView = activity.findViewById(R.id.video_badge)
    val status: TextView = activity.findViewById(R.id.video_status)
    private val name: TextView = activity.findViewById(R.id.video_name)
    private val avatar: AvatarView = activity.findViewById(R.id.video_avatar)
    private val remote: FrameView = activity.findViewById(R.id.video_remote)
    private val local: FrameView = activity.findViewById(R.id.video_local)
    private val mute: ImageButton = activity.findViewById(R.id.video_mute)
    private val speaker: ImageButton = activity.findViewById(R.id.video_speaker)

    private val camera = CameraCapture(this)

    @Volatile
    private var link: VideoLink? = null
    private var cameraOn = false
    private var front = true

    private val orientation = object : OrientationEventListener(activity) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees != ORIENTATION_UNKNOWN) camera.deviceRotation = (degrees + 45) / 90 * 90 % 360
        }
    }

    init {
        val flip = activity.findViewById<View>(R.id.video_flip)
        if (Camera.getNumberOfCameras() < 2) flip.visibility = View.GONE
        flip.setOnClickListener {
            if (cameraOn) {
                front = !front
                camera.start(front)
            }
        }
    }

    fun setName(value: String) {
        name.text = value
        avatar.setName(value)
    }

    fun setAudio(muted: Boolean, loud: Boolean) {
        mute.setBackgroundResource(if (muted) R.drawable.bg_btn_light else R.drawable.bg_btn_neutral)
        mute.setImageResource(if (muted) R.drawable.ic_mic_off_dark else R.drawable.ic_mic)
        speaker.setBackgroundResource(if (loud) R.drawable.bg_btn_light else R.drawable.bg_btn_neutral)
        speaker.setImageResource(if (loud) R.drawable.ic_volume_up_dark else R.drawable.ic_volume_up)
    }

    /** Pass the call's video link while it should be live, or null to stop. */
    fun update(next: VideoLink?) {
        val old = link
        if (next !== old) {
            old?.onFrame = null
            link = next
            remote.show(null, 0, false)
            avatar.visibility = View.VISIBLE
            next?.onFrame = { bitmap, rotation ->
                remote.show(bitmap, rotation, false)
                avatar.post { avatar.visibility = if (bitmap == null) View.VISIBLE else View.GONE }
            }
        }
        val wanted = next != null && allowed()
        if (wanted && !cameraOn) {
            cameraOn = true
            orientation.enable()
            camera.start(front)
        } else if (!wanted && cameraOn) {
            cameraOn = false
            orientation.disable()
            camera.stop {
                old?.send(ByteArray(0), 0)
                local.show(null, 0, false)
            }
        }
    }

    fun release() {
        update(null)
        camera.quit()
    }

    private fun allowed(): Boolean = Build.VERSION.SDK_INT < 23 ||
        activity.checkPermission(Manifest.permission.CAMERA, Process.myPid(), Process.myUid()) ==
        PackageManager.PERMISSION_GRANTED

    override fun onFrame(jpeg: ByteArray, upright: Int, sent: Int, front: Boolean) {
        link?.send(jpeg, sent)
        val options = BitmapFactory.Options()
        options.inSampleSize = 2
        local.show(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options), upright, front)
    }

    override fun onCameraError() {
        activity.runOnUiThread { Toast.makeText(activity, R.string.camera_failed, Toast.LENGTH_SHORT).show() }
    }
}
