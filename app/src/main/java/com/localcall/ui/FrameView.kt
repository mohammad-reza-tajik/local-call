package com.localcall.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Draws one video frame: portrait frames fill the view, landscape frames are shown whole. */
class FrameView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private class Frame(val bitmap: Bitmap, val rotation: Int, val mirror: Boolean)

    @Volatile
    private var frame: Frame? = null
    private val matrix2 = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Safe from any thread. */
    fun show(bitmap: Bitmap?, rotation: Int, mirror: Boolean) {
        frame = if (bitmap == null) null else Frame(bitmap, rotation, mirror)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val f = frame ?: return
        val w = f.bitmap.width.toFloat()
        val h = f.bitmap.height.toFloat()
        val turned = f.rotation % 180 != 0
        val shownW = if (turned) h else w
        val shownH = if (turned) w else h
        val sx = width / shownW
        val sy = height / shownH
        val scale = if (shownH >= shownW) maxOf(sx, sy) else minOf(sx, sy)
        matrix2.reset()
        matrix2.postTranslate(-w / 2, -h / 2)
        matrix2.postRotate(f.rotation.toFloat())
        matrix2.postScale(if (f.mirror) -scale else scale, scale)
        matrix2.postTranslate(width / 2f, height / 2f)
        canvas.clipRect(0, 0, width, height)
        canvas.drawBitmap(f.bitmap, matrix2, paint)
    }
}
