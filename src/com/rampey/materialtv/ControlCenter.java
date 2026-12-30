package com.rampey.materialtv;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** The bar in the top right corner, opened from the clock, with quick controls or the live cameras below it. */
final class ControlCenter extends FrameLayout {
    interface Host {
        void home();
        void settings();
        void power();
        void wifi();
        void sheet(String name);
        void remotes();
        void accessibility();
        void search();
        void hiddenApps();
        /** The cameras take the place of the song, or give it back. */
        void watching(boolean on);
        void frost();
        String network();
        boolean online();
        boolean quiet();
        String sleepLabel();
    }

    private final List<Button> buttons = new ArrayList<>();
    private final TextView clock, hint;
    private final Host host;
    private final CctvPanel cctv;
    private final Button controlsTab, cctvTab;

    /** @param cctv outlives these controls, so that the cameras are quick to come back */
    ControlCenter(Context c, Host host, CctvPanel cctv) {
        super(c);
        this.host = host;
        setClipChildren(false);
        clock = Ui.text(c, "", 26, 0xE6FFFFFF, 600);
        clock.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        Ui.put(this, clock, 1420, 53, 176, 55);

        // The cameras come first, so that going from the controls to the settings does not open them.
        cctvTab = round(1632, 53, 55, R.drawable.ic_cctv, "CCTV", this::openCctv, 0.9f);
        cctvTab.setTag("cctv");
        round(1692, 53, 55, R.drawable.ic_home, "Home", host::home, 0.9f);
        controlsTab = round(1752, 53, 55, R.drawable.ic_controls, "Kontrol cepat", () -> tab(false), 0.9f);
        round(1812, 53, 55, R.drawable.ic_settings, "Pengaturan", host::settings, 0.9f);

        Button power = new Button(c, 1422, 131, 205, 205, 50, R.drawable.ic_power, "Matikan", host::power);
        power.big();
        wide(1646, 131, R.drawable.ic_wifi, "Wi-Fi", host::wifi).sub = host::network;
        wide(1646, 243, R.drawable.ic_moon, "Jangan\nganggu", () -> host.sheet("dnd"));
        wide(1422, 354, R.drawable.ic_audio, "Audio", () -> host.sheet("audio"));
        wide(1646, 354, R.drawable.ic_timer, "Timer\ntidur", () -> host.sheet("sleep")).sub = host::sleepLabel;
        round(1422, 466, 94, R.drawable.ic_gamepad, "Remote dan perangkat", host::remotes, 0.55f);
        round(1534, 466, 94, R.drawable.ic_accessibility, "Aksesibilitas", host::accessibility, 0.55f);
        round(1646, 466, 94, R.drawable.ic_hdmi, "Input", () -> host.sheet("inputs"), 0.55f);
        round(1758, 466, 94, R.drawable.ic_search, "Cari", host::search, 0.55f);
        Button hidden = new Button(c, 1422, 622, 430, 66, 33, 0, "Aplikasi tersembunyi", host::hiddenApps);
        hidden.label.setGravity(Gravity.CENTER);

        hint = Ui.text(c, "", 24, 0xFFFFFFFF, 600);
        hint.setGravity(Gravity.CENTER);
        hint.setShadowLayer(Ui.p(8), 0, Ui.p(1), 0x99000000);
        Ui.put(this, hint, 1422, 574, 430, 36);
        this.cctv = cctv;
        cctv.park();
        addView(cctv, Ui.fill());
    }

    // ---- what is below the bar ----

    private final Runnable showCctv = () -> tab(true);

    private void tab(boolean cameras) {
        removeCallbacks(showCctv);
        if (cameras == (cctv.getVisibility() == VISIBLE)) return;
        for (Button b : buttons) if (!b.inBar()) b.setVisibility(cameras ? GONE : VISIBLE);
        hint.setVisibility(cameras ? GONE : VISIBLE);
        cctv.setVisibility(cameras ? VISIBLE : GONE);
        cctv.setAlpha(0f);
        cctv.animate().alpha(1f).setDuration(200).start();
        host.watching(cameras);
    }

    void openCctv() {
        boolean open = cctv.getVisibility() == VISIBLE;
        tab(true);
        if (open) { cctv.retry(); cctv.enter(); }
    }

    /** From one camera on the whole screen back to the panel. */
    boolean back() {
        return cctv.back();
    }

    private Button wide(float x, float y, int icon, String label, Runnable action) {
        return new Button(getContext(), x, y, 205, 94, 47, icon, label, action);
    }

    private Button round(float x, float y, float size, int icon, String label, Runnable action, float frost) {
        Button b = new Button(getContext(), x, y, size, size, size / 2, icon, label, action);
        b.hinted = size > 60;
        b.label.setVisibility(GONE);
        b.centreIcon();
        return b;
    }

    List<GlassView> glass() {
        List<GlassView> out = new ArrayList<>();
        for (Button b : buttons) out.add(b.glass);
        out.addAll(cctv.glass());
        return out;
    }

    void setClock(String s) {
        clock.setText(s);
    }

    void refresh() {
        for (Button b : buttons) b.show();
    }

    void focusFirst() {
        controlsTab.requestFocus();
    }

    /** Move to the nearest button in that direction, favouring ones that line up. */
    boolean move(int dx, int dy) {
        View from = findFocus();
        if (cctv.findFocus() != null) {
            if (!cctv.move(dx, dy)) cctvTab.requestFocus();
            return true;
        }
        if (!(from instanceof Button)) { focusFirst(); return true; }
        if (from == cctvTab && dy > 0) tab(true);
        if (dy > 0 && cctv.getVisibility() == VISIBLE) { cctv.enter(); return true; }
        Button a = (Button) from, best = null;
        float bestScore = Float.MAX_VALUE;
        for (Button b : buttons) {
            if (b == a || b.getVisibility() != VISIBLE) continue;
            float along = dx != 0 ? (b.cx() - a.cx()) * dx : (b.cy() - a.cy()) * dy;
            float gap = dx != 0 ? Math.max(0, Math.abs(b.cy() - a.cy()) - (a.h + b.h) / 2) : Math.max(0, Math.abs(b.cx() - a.cx()) - (a.w + b.w) / 2);
            float off = dx != 0 ? Math.abs(b.cy() - a.cy()) : Math.abs(b.cx() - a.cx());
            // The edges must really be past each other, or a tall tile would count as "beside" what is above it.
            float edge = dx != 0 ? along - (a.w + b.w) / 2 : along - (a.h + b.h) / 2;
            if (edge < -2) continue;
            if (dx != 0 && gap > 0) continue;
            float score = edge + gap * 3 + off * 0.4f;
            if (score < bestScore) { bestScore = score; best = b; }
        }
        if (best == null) return false;
        best.requestFocus();
        return true;
    }

    private final class Button extends FrameLayout {
        final float x, y, w, h;
        final GlassView glass;
        final ImageView icon;
        final TextView label;
        final int iconRes;
        Supplier<String> sub;
        boolean hinted;

        Button(Context c, float x, float y, float w, float h, float radius, int iconRes, String text, Runnable action) {
            super(c);
            this.x = x; this.y = y; this.w = w; this.h = h;
            this.iconRes = iconRes;
            setFocusable(true);
            setClickable(true);
            setDefaultFocusHighlightEnabled(false);
            setContentDescription(text.replace('\n', ' '));
            setOnClickListener(v -> { action.run(); refresh(); });
            glass = new GlassView(c, x, y, w, h, radius, 0.55f, 0.24f);
            addView(glass, Ui.fill());
            icon = new ImageView(c);
            if (iconRes != 0) icon.setImageResource(iconRes);
            float size = 44;
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(Ui.p(size), Ui.p(size), Gravity.CENTER_VERTICAL);
            il.leftMargin = Ui.p(26);
            addView(icon, il);
            label = Ui.text(c, text, 22, 0xFFFFFFFF, 560);
            label.setSingleLine(false);
            label.setMaxLines(2);
            FrameLayout.LayoutParams ll = Ui.fill();
            ll.leftMargin = Ui.p(iconRes == 0 ? 0 : 82);
            ll.rightMargin = Ui.p(iconRes == 0 ? 0 : 8);
            addView(label, ll);
            buttons.add(this);
            Ui.put(ControlCenter.this, this, x, y, w, h);
            paint(false);
        }

        boolean inBar() { return y < 100; }
        float cx() { return x + w / 2; }
        float cy() { return y + h / 2; }

        void big() {
            FrameLayout.LayoutParams il = (LayoutParams) icon.getLayoutParams();
            il.width = il.height = Ui.p(112);
            il.leftMargin = 0;
            il.topMargin = Ui.p(34);
            il.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            FrameLayout.LayoutParams ll = (LayoutParams) label.getLayoutParams();
            ll.leftMargin = 0;
            ll.rightMargin = 0;
            ll.topMargin = Ui.p(148);
            ll.height = Ui.p(40);
            label.setGravity(Gravity.CENTER);
        }

        void centreIcon() {
            FrameLayout.LayoutParams il = (LayoutParams) icon.getLayoutParams();
            il.width = il.height = Ui.p(h * 0.5f);
            il.leftMargin = 0;
            il.gravity = Gravity.CENTER;
        }

        void show() {
            if (sub != null) {
                String s = sub.get();
                String name = getContentDescription().toString().split(",")[0];
                label.setText(s.isEmpty() ? (iconRes == R.drawable.ic_timer ? "Timer\ntidur" : name)
                        : (iconRes == R.drawable.ic_timer ? "Timer" : name) + "\n" + s);
                setContentDescription(s.isEmpty() ? name : name + ", " + s);
            }
            paint(isFocused());
        }

        private void paint(boolean on) {
            glass.setLit(on ? 1f : 0f);
            int ink = on ? 0xFF191B1E : 0xF0FFFFFF;
            label.setTextColor(ink);
            boolean active = iconRes == R.drawable.ic_wifi && host.online() || iconRes == R.drawable.ic_moon && host.quiet();
            icon.setColorFilter(active ? (on ? 0xFF0A7BE8 : 0xFF35D6FF) : ink);
        }

        @Override protected void onFocusChanged(boolean on, int direction, android.graphics.Rect previous) {
            super.onFocusChanged(on, direction, previous);
            paint(on);
            if (on) hint.setText(hinted ? getContentDescription() : "");
            // Passing over the camera icon on the way to another one does not start the cameras.
            if (this == cctvTab) { if (on) ControlCenter.this.postDelayed(showCctv, 250); else ControlCenter.this.removeCallbacks(showCctv); }
            if (on && this == controlsTab && cctv != null) tab(false);
            setTranslationZ(on ? 1 : 0);
            animate().scaleX(on ? 1.09f : 1f).scaleY(on ? 1.09f : 1f).setInterpolator(Ui.EASE).setDuration(155).start();
        }
    }
}
