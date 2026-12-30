package com.rampey.materialtv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Live lyrics: the line being sung is bright and large, its neighbours fade away above and below. */
final class LyricsView extends View {
    private final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final List<StaticLayout> layouts = new ArrayList<>();
    private List<Lyrics.Line> lines = new ArrayList<>();
    private float[] tops = new float[0];
    private float at;              // which line is at the centre, moving smoothly between whole numbers
    private int index = -1;
    private boolean synced;
    private String message = "";
    private ValueAnimator animator;

    LyricsView(Context c) {
        super(c);
        paint.setTypeface(Ui.font(c, 700));
    }

    void setTextSize(float size) {
        paint.setTextSize(size * Ui.scale);
        layoutLines();
    }

    void setMessage(String text) {
        lines = new ArrayList<>();
        message = text;
        reset();
    }

    void setLyrics(Lyrics.Result r) {
        lines = r.lines;
        synced = r.synced;
        message = "";
        reset();
    }

    private void reset() {
        if (animator != null) animator.cancel();
        index = -1;
        at = 0;
        setContentDescription(message);
        layoutLines();
    }

    private void layoutLines() {
        layouts.clear();
        int width = getWidth();
        if (width > 0) {
            tops = new float[lines.size()];
            float y = 0;
            for (int i = 0; i < lines.size(); i++) {
                String s = lines.get(i).text;
                StaticLayout l = StaticLayout.Builder.obtain(s, 0, s.length(), paint, Math.round(width * 0.94f))
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(3).setIncludePad(false).build();
                layouts.add(l);
                tops[i] = y;
                y += l.getHeight() + paint.getTextSize() * 0.52f;
            }
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutLines();
    }

    /**
     * Follow the song. Returns how long until the next line starts, or -1 when there is nothing to follow.
     * Lyrics without timestamps scroll evenly through the song and highlight no line, since the real one is unknown.
     */
    long follow(long positionMs, long durationMs) {
        if (lines.isEmpty()) return -1;
        if (!synced) {
            if (durationMs <= 0) return -1;
            glide(Math.min(lines.size() - 1, lines.size() * (float) positionMs / durationMs), 900);
            return 1000;
        }
        int now = -1;
        while (now + 1 < lines.size() && lines.get(now + 1).timeMs <= positionMs) now++;
        if (now != index) {
            index = now;
            if (now >= 0) setContentDescription(lines.get(now).text);
            glide(Math.max(0, now), 420);
            invalidate();
        }
        return now + 1 < lines.size() ? lines.get(now + 1).timeMs - positionMs : -1;
    }

    private void glide(float target, long ms) {
        if (animator != null) animator.cancel();
        if (Math.abs(target - at) > 4) {
            at = target;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(at, target).setDuration(ms);
        animator.setInterpolator(Ui.EASE);
        animator.addUpdateListener(a -> {
            at = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setShadowLayer(8 * Ui.scale, 0, 2 * Ui.scale, 0x66000000);
        if (!message.isEmpty()) {
            paint.setColor(0xB3FFFFFF);
            canvas.drawText(message, 0, getHeight() * 0.62f, paint);
            return;
        }
        if (layouts.isEmpty()) return;
        int base = Math.min(layouts.size() - 1, (int) at);
        float part = at - base;
        float focusTop = tops[base] + (base + 1 < tops.length ? (tops[base + 1] - tops[base]) * part : 0);
        float anchor = getHeight() * 0.40f;
        for (int i = 0; i < layouts.size(); i++) {
            StaticLayout l = layouts.get(i);
            float y = tops[i] - focusTop + anchor;
            if (y + l.getHeight() < 0 || y > getHeight()) continue;
            float near = Math.max(0f, 1f - Math.abs(i - at));
            boolean active = synced && index >= 0;
            float alpha = synced ? (active ? 0.36f + 0.64f * near : 0.40f) : 0.82f;
            // Fade toward both ends so lines never look cut off.
            float edge = getHeight() * 0.24f;
            alpha *= Math.max(0f, Math.min(1f, Math.min((y + l.getHeight()) / edge, (getHeight() - y - l.getHeight() * 0.5f) / edge)));
            if (alpha <= 0.01f) continue;
            float zoom = active ? 0.86f + 0.14f * near : 0.86f;
            paint.setColor(Math.round(alpha * 255) << 24 | 0xFFFFFF);
            canvas.save();
            canvas.translate(0, y);
            canvas.scale(zoom, zoom, 0, l.getHeight() / 2f);
            l.draw(canvas);
            canvas.restore();
        }
    }
}
