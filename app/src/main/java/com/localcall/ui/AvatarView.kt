package com.localcall.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Locale

/** Circle with the name's first letter; the gradient is picked from the name so each peer looks distinct. */
class AvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var name = ""
    private var letter = "?"

    init {
        textPaint.color = Color.WHITE
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.typeface = Typeface.DEFAULT_BOLD
    }

    fun setName(newName: String?) {
        name = newName?.trim() ?: ""
        letter = if (name.isEmpty()) {
            "?"
        } else {
            String(Character.toChars(name.codePointAt(0))).uppercase(Locale.getDefault())
        }
        updateShader()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateShader()
    }

    private fun updateShader() {
        if (width == 0 || height == 0) return
        val colors = PALETTE[(name.hashCode() and 0x7FFFFFFF) % PALETTE.size]
        circlePaint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f
        canvas.drawCircle(cx, cy, radius, circlePaint)

        textPaint.textSize = radius * 0.9f
        val metrics = textPaint.fontMetrics
        canvas.drawText(letter, cx, cy - (metrics.ascent + metrics.descent) / 2f, textPaint)
    }

    private companion object {
        val PALETTE = arrayOf(
            intArrayOf(0xFF2DD4BF.toInt(), 0xFF0EA5E9.toInt()),
            intArrayOf(0xFFA78BFA.toInt(), 0xFF6366F1.toInt()),
            intArrayOf(0xFFFB923C.toInt(), 0xFFEF4444.toInt()),
            intArrayOf(0xFF4ADE80.toInt(), 0xFF14B8A6.toInt()),
            intArrayOf(0xFFF472B6.toInt(), 0xFFA855F7.toInt()),
        )
    }
}
