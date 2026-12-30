package com.rampey.materialtv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;

/**
 * One prepared background: the sharp scene, and a small blurred copy. Everything here runs on a worker thread, once
 * per song, so showing glass over it costs no per-frame blur.
 */
final class Backdrop {
    static final int W = 1280, H = 720;
    private static final int SW = 160, SH = 90;

    final Bitmap scene;
    final Bitmap soft;
    private final int[] scenePixels = new int[W * H];
    private final int[] softPixels = new int[SW * SH];

    private Backdrop(Bitmap scene) {
        this.scene = scene;
        scene.getPixels(scenePixels, 0, W, 0, 0, W, H);
        Bitmap small = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(scene, W / 4, H / 4, true), SW, SH, true);
        small.getPixels(softPixels, 0, SW, 0, 0, SW, SH);
        blur(softPixels, SW, SH, 5);
        soft = Bitmap.createBitmap(softPixels, SW, SH, Bitmap.Config.ARGB_8888);
    }

    /** Leaves even small artwork as it is. */
    static final int NO_BLUR = -1;

    /** @param sharpness 0 sharp, 1 soft, 2 blurred. Small artwork is always softened a little to hide its pixels. */
    static Backdrop fromArt(Bitmap art, int sharpness, int dimPercent) {
        Bitmap src = art.getConfig() == Bitmap.Config.HARDWARE ? art.copy(Bitmap.Config.ARGB_8888, false) : art;
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int w = src.getWidth(), h = src.getHeight();
        int cw = w, ch = Math.round(w * (float) H / W);
        if (ch > h) { ch = h; cw = Math.round(h * (float) W / H); }
        // Faces sit in the upper half of most covers, so crop a little above the middle.
        int left = (w - cw) / 2, top = Math.round((h - ch) * 0.38f);
        c.drawBitmap(src, new Rect(left, top, left + cw, top + ch), new Rect(0, 0, W, H),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        int radius = sharpness == NO_BLUR ? 0 : sharpness == 2 ? 34 : sharpness == 1 ? 12 : cw < 320 ? 6 : cw < 500 ? 2 : 0;
        if (radius > 0) {
            int[] px = new int[W * H];
            out.getPixels(px, 0, W, 0, 0, W, H);
            blur(px, W, H, radius);
            out.setPixels(px, 0, W, 0, 0, W, H);
        }
        scrim(c, dimPercent);
        return new Backdrop(out);
    }

    /** Shade the artwork just enough for the lyrics on the left and the clock on the right to read. */
    private static void scrim(Canvas c, int dimPercent) {
        Paint p = new Paint(Paint.DITHER_FLAG);
        c.drawColor(Math.round(255 * dimPercent / 100f) << 24);
        p.setShader(new LinearGradient(0, 0, W * 0.75f, 0, 0x99000000, 0, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new LinearGradient(0, H * 0.45f, 0, H, 0, 0x66000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
    }

    /** Behind the logo of an app without recommendations: one flat, dark color. */
    static Backdrop plain(int color) {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        out.eraseColor(color);
        return new Backdrop(out);
    }

    /** The picture shown while nothing has played: layered hills at dusk, drawn here so no image is bundled. */
    static Backdrop evening() {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, H * 0.72f,
                new int[]{0xFF14204A, 0xFF4A3D7C, 0xFFB7627F, 0xFFF2A97C}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(new RadialGradient(W * 0.66f, H * 0.56f, H * 0.5f, 0xCCFFE2AE, 0x00FFD9A0, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        int[] top = {0xFF9A5F86, 0xFF6B4A7D, 0xFF43386B, 0xFF262852, 0xFF131934};
        for (int i = 0; i < top.length; i++) {
            float base = H * (0.52f + 0.105f * i), amp = H * (0.075f - 0.006f * i);
            Path hill = new Path();
            hill.moveTo(0, H);
            for (int x = 0; x <= W; x += 4) {
                double t = x / (double) W;
                double y = Math.sin(t * (5.1 + i * 1.7) + i * 2.1) * 0.6 + Math.sin(t * (12.7 + i * 3.1) + i) * 0.28
                        + Math.sin(t * (31 + i * 5) + i * 4) * 0.12;
                hill.lineTo(x, (float) (base - amp * y));
            }
            hill.lineTo(W, H);
            hill.close();
            p.setShader(new LinearGradient(0, base - amp, 0, base + H * 0.3f, top[i], 0xFF10142C, Shader.TileMode.CLAMP));
            c.drawPath(hill, p);
        }
        return new Backdrop(out);
    }

    /**
     * What a slab of glass at (x, y, w, h), in screen pixels, would show: the scene bent inward along a rounded bevel,
     * a little frosted, tinted, with a lit rim.
     */
    Bitmap lens(float x, float y, int w, int h, float radius, float screenW, float frost, float shade) {
        int[] out = new int[w * h];
        float k = W / screenW;
        float hw = w / 2f, hh = h / 2f, r = Math.min(radius, Math.min(hw, hh));
        float bevel = Math.min(r * 0.8f, Math.min(hw, hh) * 0.62f);
        float rim = Math.max(1.2f, screenW / 1100f);
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                float px = i + 0.5f - hw, py = j + 0.5f - hh;
                float qx = Math.abs(px) - (hw - r), qy = Math.abs(py) - (hh - r);
                float nx, ny, depth;
                if (qx > 0 && qy > 0) {
                    float len = (float) Math.sqrt(qx * qx + qy * qy);
                    depth = r - len;
                    nx = qx / len;
                    ny = qy / len;
                } else if (qx > qy) {
                    depth = r - qx; nx = 1; ny = 0;
                } else {
                    depth = r - qy; nx = 0; ny = 1;
                }
                if (depth <= -0.5f) continue;
                if (px < 0) nx = -nx;
                if (py < 0) ny = -ny;
                float bend = 0;
                if (depth < bevel) {
                    float t = 1 - Math.max(0, depth) / bevel;
                    bend = t * t * bevel * 1.7f;
                }
                float sx = (x + i - nx * bend) * k, sy = (y + j - ny * bend) * k;
                int a = sample(scenePixels, W, H, sx, sy);
                int b = sample(softPixels, SW, SH, sx * SW / W - 0.5f, sy * SH / H - 0.5f);
                float light = 0.05f;
                if (depth < rim * 1.6f) {
                    // Lit from the upper left; the far edge catches a weaker reflection.
                    float facing = Math.abs(nx * -0.5f + ny * -0.86f);
                    light += (0.20f + 0.42f * facing) * Math.min(1f, (rim * 1.6f - depth) / rim);
                }
                float cover = Math.min(1f, depth + 0.5f);
                int red = tone(a >> 16 & 255, b >> 16 & 255, frost, shade, light);
                int green = tone(a >> 8 & 255, b >> 8 & 255, frost, shade, light);
                int blue = tone(a & 255, b & 255, frost, shade, light);
                out[j * w + i] = Math.round(cover * 255) << 24 | red << 16 | green << 8 | blue;
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
    }

    private static int tone(int sharp, int soft, float frost, float shade, float light) {
        float v = (sharp + (soft - sharp) * frost) * (1 - shade);
        v += (255 - v) * light;
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static int sample(int[] px, int w, int h, float x, float y) {
        x = Math.max(0, Math.min(w - 1.001f, x));
        y = Math.max(0, Math.min(h - 1.001f, y));
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        int fx = (int) ((x - x0) * 256), fy = (int) ((y - y0) * 256);
        int a = px[y0 * w + x0], b = px[y0 * w + x1], c = px[y1 * w + x0], d = px[y1 * w + x1];
        int out = 0xFF000000;
        for (int s = 0; s <= 16; s += 8) {
            int upper = (a >> s & 255) * (256 - fx) + (b >> s & 255) * fx;
            int lower = (c >> s & 255) * (256 - fx) + (d >> s & 255) * fx;
            out |= (upper * (256 - fy) + lower * fy >> 16) << s;
        }
        return out;
    }

    /** Three box passes: close to a Gaussian, and the cost does not grow with the radius. */
    private static void blur(int[] px, int w, int h, int radius) {
        int[] tmp = new int[px.length];
        for (int pass = 0; pass < 3; pass++) {
            box(px, tmp, w, h, radius);
            box(tmp, px, h, w, radius);
        }
    }

    /** Blur rows of src and write them out as columns, so two calls blur both directions. */
    private static void box(int[] src, int[] dst, int w, int h, int radius) {
        int size = radius * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = src[row + Math.max(0, Math.min(w - 1, i))];
                r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255;
            }
            for (int x = 0; x < w; x++) {
                dst[x * h + y] = 0xFF000000 | r / size << 16 | g / size << 8 | b / size;
                int in = src[row + Math.min(w - 1, x + radius + 1)], old = src[row + Math.max(0, x - radius)];
                r += (in >> 16 & 255) - (old >> 16 & 255);
                g += (in >> 8 & 255) - (old >> 8 & 255);
                b += (in & 255) - (old & 255);
            }
        }
    }
}
