package com.rampey.materialtv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

/** Draws the current backdrop, crossfades to the next one, and defocuses behind the app grid. */
final class BackdropView extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect area = new Rect();
    private Backdrop current, previous;
    private float fade = 1f, softness;
    private ValueAnimator animator;

    BackdropView(Context c) {
        super(c);
    }

    void show(Backdrop next, int ms) {
        if (animator != null) animator.cancel();
        previous = current;
        current = next;
        fade = previous == null ? 1f : 0f;
        if (previous != null) {
            animator = ValueAnimator.ofFloat(0f, 1f).setDuration(ms);
            animator.addUpdateListener(a -> {
                fade = (float) a.getAnimatedValue();
                if (fade >= 1f) previous = null;
                invalidate();
            });
            animator.start();
        }
        invalidate();
    }

    /** 0: the picture as it is. 1: fully out of focus and darkened. */
    void setSoftness(float value) {
        if (value == softness) return;
        softness = value;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        area.set(0, 0, getWidth(), getHeight());
        if (previous != null) draw(canvas, previous, 1f);
        if (current != null) draw(canvas, current, fade);
        if (softness > 0) canvas.drawColor(Math.round(softness * 120) << 24);
    }

    private void draw(Canvas canvas, Backdrop b, float alpha) {
        if (softness < 1f) {
            paint.setAlpha(Math.round(alpha * 255));
            canvas.drawBitmap(b.scene, null, area, paint);
        }
        if (softness > 0f) {
            paint.setAlpha(Math.round(alpha * softness * 255));
            canvas.drawBitmap(b.soft, null, area, paint);
        }
    }
}
