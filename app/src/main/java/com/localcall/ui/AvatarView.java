package com.localcall.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import java.util.Locale;

/** Circle with the name's first letter; the gradient is picked from the name so each peer looks distinct. */
public final class AvatarView extends View {

    private static final int[][] PALETTE = {
            {0xFF2DD4BF, 0xFF0EA5E9},
            {0xFFA78BFA, 0xFF6366F1},
            {0xFFFB923C, 0xFFEF4444},
            {0xFF4ADE80, 0xFF14B8A6},
            {0xFFF472B6, 0xFFA855F7},
    };

    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String name = "";
    private String letter = "?";

    public AvatarView(Context context) {
        super(context);
        init();
    }

    public AvatarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    public void setName(String newName) {
        name = newName == null ? "" : newName.trim();
        letter = name.isEmpty()
                ? "?"
                : new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.getDefault());
        updateShader();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateShader();
    }

    private void updateShader() {
        if (getWidth() == 0 || getHeight() == 0) return;
        int[] colors = PALETTE[(name.hashCode() & 0x7FFFFFFF) % PALETTE.length];
        circlePaint.setShader(new LinearGradient(0, 0, getWidth(), getHeight(),
                colors[0], colors[1], Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(getWidth(), getHeight()) / 2f;
        canvas.drawCircle(cx, cy, radius, circlePaint);

        textPaint.setTextSize(radius * 0.9f);
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        canvas.drawText(letter, cx, cy - (metrics.ascent + metrics.descent) / 2f, textPaint);
    }
}
