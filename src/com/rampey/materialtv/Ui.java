package com.rampey.materialtv;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/** Shared measurements. The layout is designed on a 1920-wide canvas and scaled to the panel, whatever its density. */
final class Ui {
    static final PathInterpolator EASE = new PathInterpolator(0.2f, 0.8f, 0.2f, 1f);
    private static final Map<Integer, Typeface> FONTS = new HashMap<>();
    static float scale = 1f;

    private Ui() { }

    static void init(Context c) {
        scale = c.getResources().getDisplayMetrics().widthPixels / 1920f;
    }

    static int p(float v) {
        return Math.round(v * scale);
    }

    static Typeface font(Context c, int weight) {
        Typeface t = FONTS.get(weight);
        if (t == null) {
            try {
                t = new Typeface.Builder(c.getAssets(), "GoogleSansFlex.ttf")
                        .setFontVariationSettings("'wght' " + weight + ", 'opsz' 24, 'ROND' 0").build();
            } catch (RuntimeException ignored) {
            }
            if (t == null) {
                android.util.Log.w("NanOS", "font bawaan dipakai, berat " + weight);
                t = Typeface.create(Typeface.SANS_SERIF, weight, false);
            }
            FONTS.put(weight, t);
        }
        return t;
    }

    static TextView text(Context c, CharSequence value, float size, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * scale);
        t.setTextColor(color);
        t.setTypeface(font(c, weight));
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    /** Place a child on the 1920x1080 canvas. */
    static <V extends View> V put(ViewGroup parent, V child, float x, float y, float w, float h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(p(w), p(h));
        lp.leftMargin = p(x);
        lp.topMargin = p(y);
        parent.addView(child, lp);
        return child;
    }

    static FrameLayout layer(Context c) {
        FrameLayout f = new FrameLayout(c);
        f.setClipChildren(false);
        f.setClipToPadding(false);
        return f;
    }

    static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
