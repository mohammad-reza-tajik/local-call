package com.localcall.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** A thin rounded progress bar, drawn by hand so it looks the same on every Android version. */
class LineProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var percent = 0

    fun setColors(trackColor: Int, fillColor: Int) {
        track.color = trackColor
        fill.color = fillColor
        invalidate()
    }

    fun setPercent(value: Int) {
        val clamped = maxOf(0, minOf(100, value))
        if (clamped == percent) return
        percent = clamped
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, track)
        if (percent > 0) {
            rect.set(0f, 0f, maxOf(h, w * percent / 100f), h)
            canvas.drawRoundRect(rect, radius, radius, fill)
        }
    }
}
