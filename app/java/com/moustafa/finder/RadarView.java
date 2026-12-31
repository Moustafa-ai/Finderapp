package com.moustafa.finder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * Radar animation with the closeness number in the middle. Bluetooth gives no direction,
 * so nothing is drawn at an angle: only the ring around the center tells the distance.
 */
final class RadarView extends View {
    private static final int LOST = 0xFF64748B;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix rotation = new Matrix();
    private SweepGradient sweep;
    private int sweepColor;
    private int percent;
    private boolean lost = true;

    RadarView(Context context) {
        super(context);
    }

    void show(int percent, boolean lost) {
        this.percent = percent;
        this.lost = lost;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(cx, cy) * 0.92f;
        if (radius <= 0) return;
        float unit = radius / 100f;
        int color = lost ? LOST : Signal.color(percent);
        int rgb = color & 0x00FFFFFF;
        long now = SystemClock.uptimeMillis();

        // soft outer backdrop
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x18000000 | rgb);
        canvas.drawCircle(cx, cy, radius, paint);

        // concentric rings and crosshairs
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit * 0.7f);
        paint.setColor(0x44000000 | rgb);
        for (int i = 1; i <= 4; i++) {
            canvas.drawCircle(cx, cy, radius * i / 4f, paint);
        }
        canvas.drawLine(cx - radius, cy, cx + radius, cy, paint);
        canvas.drawLine(cx, cy - radius, cx, cy + radius, paint);

        // subtle outer degree ticks
        paint.setStrokeWidth(unit * 0.8f);
        paint.setColor(0x55000000 | rgb);
        for (int deg = 0; deg < 360; deg += 15) {
            double rad = Math.toRadians(deg);
            float inner = (deg % 45 == 0) ? radius * 0.92f : radius * 0.955f;
            canvas.drawLine(
                    (float) (cx + Math.cos(rad) * inner),
                    (float) (cy + Math.sin(rad) * inner),
                    (float) (cx + Math.cos(rad) * radius),
                    (float) (cy + Math.sin(rad) * radius),
                    paint);
        }

        if (!lost) {
            // rotating sweep
            if (sweep == null || sweepColor != color) {
                sweep = new SweepGradient(cx, cy,
                        new int[] {rgb, rgb, 0x99000000 | rgb},
                        new float[] {0f, 0.72f, 1f});
                sweepColor = color;
            }
            rotation.setRotate((now % 2200) * 360f / 2200f, cx, cy);
            sweep.setLocalMatrix(rotation);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(sweep);
            paint.setColor(0xFF000000);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setShader(null);

            // pulse leaving the center, faster when closer
            long period = Signal.beepInterval(percent) + 400;
            float t = (now % period) / (float) period;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(unit * 2.2f);
            paint.setColor(((int) (210 * (1 - t)) << 24) | rgb);
            canvas.drawCircle(cx, cy, radius * (0.34f + 0.66f * t), paint);

            // distance ring: far away = wide ring, very close = hugging the center
            paint.setStrokeWidth(unit * 3.2f);
            paint.setColor(color);
            canvas.drawCircle(cx, cy, radius * (0.40f + 0.56f * (100 - percent) / 100f), paint);
        }

        // center halo + disc
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33000000 | rgb);
        canvas.drawCircle(cx, cy, radius * 0.39f, paint);
        paint.setColor(color);
        canvas.drawCircle(cx, cy, radius * 0.33f, paint);

        // closeness number
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(radius * 0.27f);
        float numY = cy - (paint.descent() + paint.ascent()) / 2f - (lost ? 0 : radius * 0.03f);
        canvas.drawText(lost ? "؟" : String.valueOf(percent), cx, numY, paint);

        if (!lost) {
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(radius * 0.10f);
            paint.setColor(0xDDFFFFFF);
            canvas.drawText("%", cx, cy + radius * 0.18f, paint);
        }

        if (isShown()) postInvalidateOnAnimation();
    }
}
