package com.rampey.materialtv;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** A vertical list of pills. The settings page, the control-centre sheets and the tile menu are all this. */
final class ListPanel extends FrameLayout {
    static final class Style {
        final float x, y, width, row, pitch, text, radius;
        final int rest, visible;
        final boolean glass;

        Style(float x, float y, float width, float row, float pitch, float text, float radius, int rest, int visible, boolean glass) {
            this.x = x; this.y = y; this.width = width; this.row = row; this.pitch = pitch;
            this.text = text; this.radius = radius; this.rest = rest; this.visible = visible; this.glass = glass;
        }
    }

    static final Style SETTINGS = new Style(1078, 205, 778, 66, 78.6f, 36, 33, 0x40FFFFFF, 11, false);
    static final Style SHEET = new Style(1354, 120, 514, 73, 88.2f, 24, 36, 0, 10, true);

    private final Style style;
    private final List<Row> rows;
    private final List<Item> items = new ArrayList<>();
    private int top;

    ListPanel(Context c, Style style, List<Row> rows) {
        super(c);
        this.style = style;
        this.rows = rows;
        setClipChildren(false);
        for (int i = 0; i < rows.size(); i++) {
            Item item = new Item(c, rows.get(i), style.y + i * style.pitch);
            items.add(item);
            Ui.put(this, item, style.x, style.y + i * style.pitch, style.width, style.row);
            if (i >= style.visible) item.setAlpha(0f);
        }
    }

    List<GlassView> glass() {
        List<GlassView> out = new ArrayList<>();
        for (Item i : items) if (i.glass != null) out.add(i.glass);
        return out;
    }

    void focus(int index) {
        if (items.isEmpty()) return;
        items.get(Math.max(0, Math.min(items.size() - 1, index))).requestFocus();
    }

    int focused() {
        for (int i = 0; i < items.size(); i++) if (items.get(i).isFocused()) return i;
        return -1;
    }

    void refresh() {
        for (Item i : items) i.show();
    }

    /** Up/down walk the list, left/right change an adjustable row. Returns whether the key did something. */
    boolean move(int dx, int dy) {
        int i = focused();
        if (i < 0) { focus(0); return true; }
        if (dy != 0) {
            int next = i + dy;
            if (next < 0 || next >= items.size()) return false;
            scrollTo(next);
            items.get(next).requestFocus();
            return true;
        }
        if (rows.get(i).adjust == null) return false;
        rows.get(i).adjust.accept(dx);
        refresh();
        return true;
    }

    private void scrollTo(int index) {
        int next = top;
        if (index < top + 1) next = Math.max(0, index - 1);
        if (index > top + style.visible - 2) next = Math.min(Math.max(0, items.size() - style.visible), index - style.visible + 2);
        if (next == top) return;
        top = next;
        for (int i = 0; i < items.size(); i++) {
            boolean in = i >= top && i < top + style.visible;
            items.get(i).animate().translationY(-Ui.p(style.pitch) * top).alpha(in ? 1f : 0f)
                    .setInterpolator(Ui.EASE).setDuration(220).start();
        }
    }

    private final class Item extends FrameLayout {
        final Row row;
        GlassView glass;
        final TextView label, value;
        ImageView chevron;

        Item(Context c, Row row, float y) {
            super(c);
            this.row = row;
            setFocusable(true);
            setClickable(true);
            setDefaultFocusHighlightEnabled(false);
            setOnClickListener(v -> { row.action.run(); refresh(); });
            if (style.glass) {
                glass = new GlassView(c, style.x, y, style.width, style.row, style.radius, 0.75f, 0.30f);
                addView(glass, Ui.fill());
            }
            float pad = style.row * 0.46f;
            label = Ui.text(c, row.label, style.text, 0xFFFFFFFF, style == SETTINGS ? 700 : 600);
            FrameLayout.LayoutParams ll = Ui.fill();
            ll.leftMargin = Ui.p(pad);
            ll.rightMargin = Ui.p(pad);
            addView(label, ll);
            value = Ui.text(c, "", style.text * (style == SETTINGS ? 0.8f : 0.92f), 0xB3FFFFFF, 500);
            value.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            FrameLayout.LayoutParams vl = new FrameLayout.LayoutParams(Ui.p(style.width * 0.52f), LayoutParams.MATCH_PARENT, Gravity.END);
            vl.rightMargin = Ui.p(row.opens ? pad + style.row * 0.4f : pad);
            addView(value, vl);
            if (row.opens) {
                chevron = new ImageView(c);
                chevron.setImageResource(R.drawable.ic_chevron);
                FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(Ui.p(style.row * 0.5f), Ui.p(style.row * 0.5f), Gravity.END | Gravity.CENTER_VERTICAL);
                cl.rightMargin = Ui.p(pad * 0.7f);
                addView(chevron, cl);
            }
            paint(false);
            show();
        }

        void show() {
            String v = row.value.get();
            value.setText(v);
            // The label gives way so a long value never runs into it.
            ((LayoutParams) label.getLayoutParams()).rightMargin = Ui.p(v.isEmpty() ? style.row * 0.8f : 0)
                    + (v.isEmpty() ? 0 : Math.min(Ui.p(style.width * 0.52f), Math.round(value.getPaint().measureText(v)) + Ui.p(style.row * 1.1f)));
            label.requestLayout();
            setContentDescription(v.isEmpty() ? row.label : row.label + ", " + v);
        }

        private void paint(boolean on) {
            if (glass != null) {
                glass.setLit(on ? 1f : 0f);
            } else {
                GradientDrawable d = new GradientDrawable();
                d.setCornerRadius(style.radius * Ui.scale);
                d.setColor(on ? 0xFFFFFFFF : style.rest);
                setBackground(d);
            }
            label.setTextColor(on ? 0xFF1B1D22 : 0xFFFFFFFF);
            value.setTextColor(on ? 0xFF5A5E68 : 0xB3FFFFFF);
            if (chevron != null) chevron.setColorFilter(on ? 0xFF3A4654 : 0xB3FFFFFF);
        }

        @Override protected void onFocusChanged(boolean on, int direction, android.graphics.Rect previous) {
            super.onFocusChanged(on, direction, previous);
            paint(on);
            animate().scaleX(on ? 1.018f : 1f).scaleY(on ? 1.07f : 1f).setInterpolator(Ui.EASE).setDuration(150).start();
        }
    }
}
