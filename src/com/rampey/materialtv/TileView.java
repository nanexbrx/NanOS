package com.rampey.materialtv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewOutlineProvider;

/** One app: its banner in a rounded card that grows when focused and wobbles while being moved. */
final class TileView extends View {
    static final float RADIUS = 30, ZOOM = 1.22f;
    AppStore.App app;
    private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap shown;
    private boolean moving;

    TileView(Context c) {
        super(c);
        setFocusable(true);
        setClickable(true);
        setLongClickable(true);
        setDefaultFocusHighlightEnabled(false);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1f, 1.6f * Ui.scale));
        setElevation(Ui.p(10));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), RADIUS * Ui.scale);
            }
        });
    }

    void bind(AppStore.App a) {
        app = a;
        setContentDescription(a.label);
        if (shown != a.art) {
            shown = a.art;
            art.setShader(new BitmapShader(shown, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            fit(getWidth(), getHeight());
            invalidate();
        }
    }

    void setMoving(boolean on) {
        moving = on;
        animate().rotation(on ? 1.6f : 0f).setDuration(160).start();
        invalidate();
    }

    private void fit(int w, int h) {
        if (shown == null || w == 0) return;
        Matrix m = new Matrix();
        m.setScale(w / (float) shown.getWidth(), h / (float) shown.getHeight());
        art.getShader().setLocalMatrix(m);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        fit(w, h);
    }

    @Override protected void onFocusChanged(boolean on, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(on, direction, previous);
        animate().scaleX(on ? ZOOM : 1f).scaleY(on ? ZOOM : 1f).translationZ(on ? Ui.p(22) : 0)
                .setInterpolator(Ui.EASE).setDuration(190).start();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float r = RADIUS * Ui.scale, in = rim.getStrokeWidth() / 2;
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, art);
        rim.setColor(moving ? 0xFFFFFFFF : isFocused() ? 0x99FFFFFF : 0x40FFFFFF);
        canvas.drawRoundRect(in, in, getWidth() - in, getHeight() - in, r, r, rim);
    }
}
