package com.rampey.materialtv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.concurrent.Executor;

/** A slab of glass at a fixed place on the 1920x1080 canvas. Its picture is computed once per backdrop. */
final class GlassView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float x, y, w, h, radius, frost, shade;
    private Bitmap lens, previous;
    private float fade = 1f, plain, lit;
    private int request;
    private ValueAnimator animator;

    GlassView(Context c, float x, float y, float w, float h, float radius, float frost, float shade) {
        super(c);
        this.x = x; this.y = y; this.w = w; this.h = h;
        this.radius = radius; this.frost = frost; this.shade = shade;
    }

    void setBackdrop(Backdrop b, Executor worker) {
        int id = ++request;
        int pw = Ui.p(w), ph = Ui.p(h);
        float s = Ui.scale;
        worker.execute(() -> {
            Bitmap made = b.lens(x * s, y * s, pw, ph, radius * s, 1920 * s, frost, shade);
            post(() -> { if (id == request) swap(made); });
        });
    }

    private void swap(Bitmap next) {
        if (animator != null) animator.cancel();
        previous = lens;
        lens = next;
        fade = previous == null ? 1f : 0f;
        if (previous != null) {
            animator = ValueAnimator.ofFloat(0f, 1f).setDuration(900);
            animator.addUpdateListener(a -> {
                fade = (float) a.getAnimatedValue();
                if (fade >= 1f) previous = null;
                invalidate();
            });
            animator.start();
        }
        invalidate();
    }

    /** 1 replaces the refracted picture with a plain translucent slab, for when the glass has moved elsewhere. */
    void setPlain(float value) {
        if (value == plain) return;
        plain = value;
        invalidate();
    }

    /** Focus: the glass turns solid white. */
    void setLit(float value) {
        lit = value;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float r = radius * Ui.scale;
        if (lens == null || plain > 0) {
            float k = lens == null ? 1f : plain;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Math.round(k * 26) << 24 | 0xFFFFFF);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 1.5f * Ui.scale));
            paint.setColor(Math.round(k * 70) << 24 | 0xFFFFFF);
            canvas.drawRoundRect(1, 1, getWidth() - 1, getHeight() - 1, r, r, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF000000);
        }
        if (lens != null && plain < 1f && lit < 1f) {
            if (previous != null) {
                paint.setAlpha(Math.round((1 - plain) * 255));
                canvas.drawBitmap(previous, 0, 0, paint);
            }
            paint.setAlpha(Math.round((1 - plain) * fade * 255));
            canvas.drawBitmap(lens, 0, 0, paint);
        }
        if (lit > 0) {
            paint.setColor(Math.round(lit * 247) << 24 | 0xFAFAF8);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, paint);
        }
        paint.setColor(0xFF000000);
    }
}
