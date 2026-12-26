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
    private static final int LOST = 0xFF6B7280;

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
        float radius = Math.min(cx, cy) * 0.96f;
        float unit = radius / 100f;
        int color = lost ? LOST : Signal.color(percent);
        int rgb = color & 0x00FFFFFF;
        long now = SystemClock.uptimeMillis();

        // background and rings
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x22000000 | rgb);
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit * 0.6f);
        paint.setColor(0x66000000 | rgb);
        for (int i = 1; i <= 4; i++) canvas.drawCircle(cx, cy, radius * i / 4f, paint);
        canvas.drawLine(cx - radius, cy, cx + radius, cy, paint);
        canvas.drawLine(cx, cy - radius, cx, cy + radius, paint);

        if (!lost) {
            // rotating sweep
            if (sweep == null || sweepColor != color) {
                sweep = new SweepGradient(cx, cy,
                        new int[] {rgb, rgb, 0xB0000000 | rgb},
                        new float[] {0f, 0.7f, 1f});
                sweepColor = color;
            }
            rotation.setRotate((now % 2400) * 360f / 2400f, cx, cy);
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
            paint.setStrokeWidth(unit * 2f);
            paint.setColor(((int) (200 * (1 - t)) << 24) | rgb);
            canvas.drawCircle(cx, cy, radius * (0.36f + 0.64f * t), paint);

            // distance ring: far away = wide ring, very close = hugging the center
            paint.setStrokeWidth(unit * 3f);
            paint.setColor(color);
            canvas.drawCircle(cx, cy, radius * (0.42f + 0.55f * (100 - percent) / 100f), paint);
        }

        // center disc with the number
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(cx, cy, radius * 0.36f, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(radius * 0.32f);
        float baseline = cy - (paint.descent() + paint.ascent()) / 2f;
        canvas.drawText(lost ? "؟" : String.valueOf(percent), cx, baseline, paint);

        if (isShown()) postInvalidateOnAnimation();
    }
}
