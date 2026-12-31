package com.moustafa.finder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/**
 * Compact live sparkline of recent signal percentage (0..100) so the user
 * can see at a glance whether they are walking closer or farther away.
 */
final class SignalGraphView extends View {
    private static final int MAX_POINTS = 32;

    private final int[] points = new int[MAX_POINTS];
    private int count;
    private int head;
    private int currentColor = 0xFF3B82F6;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    SignalGraphView(Context context) {
        super(context);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setColor(0x22FFFFFF);
    }

    void reset() {
        count = 0;
        head = 0;
        invalidate();
    }

    void push(int percent, int color) {
        points[head] = Math.max(0, Math.min(100, percent));
        head = (head + 1) % MAX_POINTS;
        if (count < MAX_POINTS) count++;
        currentColor = color;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float pad = 4 * density;
        float graphW = w - pad * 2;
        float graphH = h - pad * 2;

        gridPaint.setStrokeWidth(1 * density);
        canvas.drawLine(pad, pad + graphH * 0.5f, w - pad, pad + graphH * 0.5f, gridPaint);

        if (count < 2) return;

        linePath.reset();
        fillPath.reset();

        int start = (head - count + MAX_POINTS) % MAX_POINTS;
        float stepX = graphW / (MAX_POINTS - 1);
        float offsetX = w - pad - (count - 1) * stepX;

        float firstX = offsetX;
        float lastX = offsetX;
        for (int i = 0; i < count; i++) {
            int val = points[(start + i) % MAX_POINTS];
            float x = offsetX + i * stepX;
            float y = pad + graphH * (1f - val / 100f);
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, h - pad);
                fillPath.lineTo(x, y);
                firstX = x;
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
            lastX = x;
        }
        fillPath.lineTo(lastX, h - pad);
        fillPath.lineTo(firstX, h - pad);
        fillPath.close();

        int rgb = currentColor & 0x00FFFFFF;
        fillPaint.setShader(new LinearGradient(
                0, pad, 0, h - pad,
                0x55000000 | rgb, 0x05000000 | rgb,
                Shader.TileMode.CLAMP));
        canvas.drawPath(fillPath, fillPaint);

        linePaint.setStrokeWidth(2.2f * density);
        linePaint.setColor(currentColor);
        canvas.drawPath(linePath, linePaint);
    }
}
