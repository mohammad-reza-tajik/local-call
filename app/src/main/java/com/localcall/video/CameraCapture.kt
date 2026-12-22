@file:Suppress("DEPRECATION")

package com.localcall.video

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.Camera
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Turns camera preview frames into JPEGs. All camera work happens on one background thread. */
class CameraCapture(private val output: Output) {

    interface Output {
        /** [upright] rotates the frame for this portrait screen, [sent] for how the phone is being held. */
        fun onFrame(jpeg: ByteArray, upright: Int, sent: Int, front: Boolean)

        fun onCameraError()
    }

    /** How far the phone is turned: 0, 90, 180 or 270. */
    @Volatile
    var deviceRotation = 0

    private val handler = Handler(HandlerThread("camera").apply { start() }.looper)
    private var camera: Camera? = null
    private var texture: SurfaceTexture? = null

    fun start(front: Boolean) {
        handler.post {
            close()
            open(front)
        }
    }

    fun stop(then: () -> Unit) {
        handler.post {
            close()
            then()
        }
    }

    /** Ends the camera thread once any queued stop has run. */
    fun quit() {
        handler.post { handler.looper.quit() }
    }

    private fun open(wantFront: Boolean) {
        try {
            val info = Camera.CameraInfo()
            var id = 0
            for (i in 0 until Camera.getNumberOfCameras()) {
                Camera.getCameraInfo(i, info)
                if ((info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) == wantFront) {
                    id = i
                    break
                }
            }
            Camera.getCameraInfo(id, info)
            val front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
            val opened = Camera.open(id) ?: throw IOException("No camera")
            camera = opened
            val params = opened.parameters
            // Closest to 640x480, preferring the same 4:3 shape.
            val size = params.supportedPreviewSizes.sortedBy {
                Math.abs(it.width * it.height - 640 * 480) + Math.abs(it.width * 3 - it.height * 4) * 1000
            }.first()
            params.setPreviewSize(size.width, size.height)
            params.previewFormat = ImageFormat.NV21
            val focus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO
            if (params.supportedFocusModes?.contains(focus) == true) params.focusMode = focus
            opened.parameters = params

            val surface = SurfaceTexture(10) // Never shown; some phones need a target to deliver frames.
            texture = surface
            opened.setPreviewTexture(surface)
            repeat(2) { opened.addCallbackBuffer(ByteArray(size.width * size.height * 3 / 2)) }
            var last = 0L
            val jpeg = ByteArrayOutputStream()
            val area = Rect(0, 0, size.width, size.height)
            opened.setPreviewCallbackWithBuffer { data, source ->
                if (data != null) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= FRAME_MS) {
                        last = now
                        jpeg.reset()
                        YuvImage(data, ImageFormat.NV21, size.width, size.height, null).compressToJpeg(area, 55, jpeg)
                        val turn = if (front) 360 - deviceRotation else deviceRotation
                        output.onFrame(jpeg.toByteArray(), info.orientation, (info.orientation + turn) % 360, front)
                    }
                    source.addCallbackBuffer(data)
                }
            }
            opened.startPreview()
        } catch (e: IOException) {
            close()
            output.onCameraError()
        } catch (e: RuntimeException) {
            close()
            output.onCameraError()
        }
    }

    private fun close() {
        val open = camera
        camera = null
        if (open != null) {
            try {
                open.setPreviewCallbackWithBuffer(null)
                open.stopPreview()
            } catch (ignored: RuntimeException) {
            }
            open.release()
        }
        texture?.release()
        texture = null
    }

    private companion object {
        const val FRAME_MS = 50L
    }
}
