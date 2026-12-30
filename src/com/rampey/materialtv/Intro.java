package com.rampey.materialtv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.io.IOException;

/**
 * The opening when the TV turns on: the standby light becomes the remote, which leaps between two fallen stems
 * and makes the NanOS N; then the view flies through its button into the home screen. A port of docs/intro/intro.js, where it can be
 * watched and changed. Draws on its own thread, since the home screen is loading on the main one at that moment.
 */
final class Intro extends SurfaceView implements SurfaceHolder.Callback, Runnable {
    interface Events {
        void introShown();
        /** The story begins; until then it waits, dark, for a screen that is ready. */
        void introStarted();
        void introEnded(boolean complete);
    }

    private static final int BLACK = 0xFF0B0807, GROUND = 0xFF4A2C1F, SHADE = 0xFF3A2117, WHITE = 0xFFFFFFFF, APRICOT = 0xFFF2B48A;
    /** Canvas pixels per logo unit; when the way out starts; how long it takes, also after a key press. */
    private static final float K = 11, OUT = 3.3f, EXIT = 0.6f, EXIT_SKIPPED = 0.36f;
    private static final String NAME = "NanOS";
    private static final float SIZE = 229, GAP = 84;

    private final Events events;
    private final boolean sound, boot;
    private volatile boolean focused;
    private volatile boolean running;
    private volatile boolean skipped;
    private Thread thread;

    Intro(Context c, boolean sound, boolean boot, Events events) {
        super(c);
        this.boot = boot;
        this.sound = sound;
        this.events = events;
        setZOrderOnTop(true);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        getHolder().addCallback(this);
        letters.setTypeface(Ui.font(c, 600));
        letters.setTextSize(SIZE);
        letters.setColor(WHITE);
        for (int i = 0; i < 5; i++) total += advance[i] = letters.measureText(NAME, i, i + 1) - 0.025f * SIZE;
        total += 0.025f * SIZE;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // No change is reported to a view that is added to a window in front.
        focused = hasWindowFocus();
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        focused = has;
    }

    /** Goes to the home screen from wherever the story is. */
    void skip() { skipped = true; }

    @Override public void surfaceCreated(SurfaceHolder h) {
        running = true;
        thread = new Thread(this, "intro");
        thread.start();
    }

    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int height) { }

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        running = false;
        try {
            thread.join(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        Sound audio = sound ? Sound.open(getContext()) : null;
        Surface surface = getHolder().getSurface();
        long first = 0, last = 0, slowest = 0, readyMs = 0;
        int frames = 0, late = 0;
        // Seconds into the story, and how far the picture was from the sound at most.
        float t = 0, leftAt = -1, length = EXIT, apart = 0;
        boolean started = false, complete = false, seen = false;
        try {
            while (running) {
                long now = SystemClock.uptimeMillis(), took = now - last;
                if (first == 0) {
                    first = now;
                } else if (!started) {
                    started = settled(now, took, now - first) || skipped;
                    if (started) {
                        readyMs = now - first;
                        seen = focused;
                        post(events::introStarted);
                        if (audio != null) audio.start();
                    }
                } else if (seen && !focused && leftAt < 0 && !skipped) {
                    // Another screen came in front of it.
                    break;
                } else {
                    slowest = Math.max(slowest, took);
                    if (took > 25) late++;
                    float heard = audio == null || leftAt >= 0 ? Float.NaN : audio.heard(took);
                    if (Float.isNaN(heard)) {
                        // Without sound a held-up frame slows the story, so that no part is skipped.
                        t += Math.min(took, 60) / 1000f;
                    } else {
                        // The picture follows what comes out of the speakers, and never goes back.
                        float next = t + took / 1000f, off = heard - next;
                        // After a held-up frame it catches up in a few quick steps rather than one jump.
                        t = Math.max(t, Math.min(t + 0.1f, Math.abs(off) > 0.08f ? heard : next + off * 0.15f));
                        if (t > 0.3f) apart = Math.max(apart, Math.abs(heard - t));
                    }
                }
                last = now;
                if (leftAt < 0 && (skipped || t >= OUT)) {
                    leftAt = Math.min(t, OUT);
                    t = leftAt;
                    if (skipped) length = EXIT_SKIPPED;
                }
                float e = leftAt < 0 ? 0 : seg(t, leftAt, leftAt + length);
                Canvas c = surface.lockHardwareCanvas();
                try {
                    c.drawColor(0, PorterDuff.Mode.CLEAR);
                    c.scale(c.getWidth() / 1920f, c.getHeight() / 1080f);
                    if (e < 1) draw(c, leftAt < 0 ? t : leftAt, e);
                } finally {
                    surface.unlockCanvasAndPost(c);
                }
                if (started && audio != null) audio.drawn = t;
                if (frames++ == 0) post(events::introShown);
                if (skipped && audio != null) audio.volume(1 - e);
                if (e >= 1) {
                    complete = true;
                    break;
                }
            }
        } catch (RuntimeException gone) {
            // The surface went away under the last frame; the home screen is behind it.
        }
        Log.i("NanOS", "intro: siap setelah " + readyMs + " ms " + java.util.Arrays.toString(kept) + ", " + frames + " gambar, " + late + " terlambat, paling lama " + slowest + " ms"
                + (audio != null ? ", suara, selisih " + Math.round(apart * 1000) + " ms, jeda awal " + audio.delayMs + " ms" : "") + (complete ? "" : ", terputus"));
        // The last note may ring on over the home screen.
        if (audio != null && (!complete || skipped)) audio.cut();
        boolean whole = complete;
        post(() -> events.introEnded(whole));
    }

    private long calmSince, askedAt, hiddenMs;
    private volatile long answeredAt;
    private boolean covered;
    /** What kept it waiting, for the log: late frames, not in front, boot animation, busy main thread. */
    private final int[] kept = new int[4];

    /** Whether the TV shows this screen and keeps up with it: after a boot it is covered and busy for a while. */
    private boolean settled(long now, long took, long waited) {
        if (now - askedAt > 200) {
            // The main thread is still loading the home screen as long as it answers late.
            if (askedAt > 0 && answeredAt < askedAt) {
                calmSince = 0;
                kept[3]++;
            }
            askedAt = now;
            post(() -> answeredAt = SystemClock.uptimeMillis());
            if (boot) covered = bootAnimation();
        }
        if (took > 40) kept[0]++;
        if (!focused) {
            // Time spent behind another screen is not time spent waiting.
            kept[1]++;
            hiddenMs += took;
        }
        if (covered) kept[2]++;
        if (took > 40 || !focused || covered || answeredAt == 0) calmSince = 0;
        else if (calmSince == 0) calmSince = now;
        return calmSince > 0 && now - calmSince > (boot ? 700 : 250) || waited - hiddenMs > (boot ? 12_000 : 3000) || waited > 20_000;
    }

    private static boolean bootAnimation() {
        try {
            Process p = new ProcessBuilder("getprop", "init.svc.bootanim").start();
            try (java.io.InputStream in = p.getInputStream()) {
                return new String(in.readAllBytes()).startsWith("running");
            }
        } catch (IOException unknown) {
            return false;
        }
    }

    /** The sound, which also is the clock of the picture: it tells what is audible now, however long the TV takes to play it. */
    private static final class Sound implements Runnable {
        private static final int RATE = 48000, BYTES = 4;
        /** Silence first, while the TV's speakers wake up. */
        private static final float LEAD = 0.25f, AHEAD = 0.4f;
        private final byte[] data;
        private final AudioTrack track;
        private final AudioTimestamp stamp = new AudioTimestamp();
        private volatile boolean cut;
        /** Second of the story on the screen. The sound is never fed far past it, so it waits when the picture is held up. */
        volatile float drawn;
        private volatile int written;
        private long startedAt, askedAt;
        private boolean known;
        private long silentMs;
        long delayMs = -1;

        private Sound(byte[] data, AudioTrack track) {
            this.data = data;
            this.track = track;
        }

        static Sound open(Context c) {
            try (java.io.InputStream in = c.getAssets().open("intro.pcm")) {
                byte[] data = in.readAllBytes();
                AudioFormat f = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build();
                AudioTrack t = new AudioTrack.Builder().setAudioFormat(f).setBufferSizeInBytes((int) (RATE * AHEAD) * BYTES)
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
                return new Sound(data, t);
            } catch (IOException | RuntimeException silent) {
                return null;
            }
        }

        void start() {
            startedAt = System.nanoTime();
            new Thread(this, "intro sound").start();
        }

        @Override public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            try {
                track.setStartThresholdInFrames(RATE / 10);
                int lead = (int) (RATE * LEAD) * BYTES, at = 0, piece = RATE / 50 * BYTES;
                byte[] silence = new byte[lead];
                boolean playing = false;
                while (!cut && at < lead + data.length) {
                    // At the end of the story the picture stands still and the last note rings on.
                    if (drawn < OUT && at / BYTES / (float) RATE - LEAD > drawn + AHEAD) {
                        Thread.sleep(8);
                        continue;
                    }
                    boolean quiet = at < lead;
                    int n = track.write(quiet ? silence : data, quiet ? at : at - lead, Math.min(piece, quiet ? lead - at : lead + data.length - at),
                            playing ? AudioTrack.WRITE_BLOCKING : AudioTrack.WRITE_NON_BLOCKING);
                    if (n < 0) break;
                    at += n;
                    written = at / BYTES;
                    // The buffer is filled before it plays, so that a busy moment does not interrupt it.
                    if (!playing && (n == 0 || written >= RATE * AHEAD * 0.9f)) {
                        track.play();
                        playing = true;
                    }
                }
                if (!cut) {
                    track.stop();
                    Thread.sleep(900);
                }
            } catch (RuntimeException | InterruptedException gone) {
                // The picture goes on without it.
            } finally {
                synchronized (this) {
                    cut = true;
                    track.release();
                }
            }
        }

        /** Second of the story that is audible when the next frame is seen; not a number once the sound does not tell. */
        synchronized float heard(long took) {
            long now = System.nanoTime();
            if (cut) return Float.NaN;
            if (now - askedAt > 50_000_000L) {
                askedAt = now;
                if (track.getTimestamp(stamp) && stamp.framePosition > 0) {
                    if (!known) delayMs = (now - startedAt) / 1_000_000 - stamp.framePosition * 1000 / RATE;
                    known = true;
                }
            }
            // A frame takes about two refreshes to reach the screen.
            if (known) return Math.max(0, Math.min(written / (float) RATE, stamp.framePosition / (float) RATE + (now - stamp.nanoTime) / 1e9f) - LEAD + 0.03f);
            // Still silent: the story waits, dark. A busy moment of the TV does not count. Then it goes on without sound,
            // because a sound that comes in late would not fit any more.
            silentMs += Math.min(took, 60);
            if (silentMs < 2500) return 0;
            cut();
            return Float.NaN;
        }

        synchronized void volume(float v) { if (!cut) track.setVolume(v); }

        synchronized void cut() {
            if (cut) return;
            cut = true;
            track.pause();
            track.flush();
        }
    }

    // ---- time ----

    private static float c01(float x) { return Math.max(0, Math.min(1, x)); }
    private static float seg(float t, float a, float b) { return c01((t - a) / (b - a)); }
    private static float lerp(float a, float b, float x) { return a + (b - a) * x; }
    private static float out(float x) { return 1 - (float) Math.pow(1 - x, 3); }
    private static float inOut(float x) { return x < 0.5f ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2; }
    private static float hump(float x) { return (float) Math.sin(Math.PI * c01(x)); }
    private static float spring(float t, float w, float d) { return t <= 0 ? 0 : 1 - (float) (Math.exp(-d * t) * Math.cos(w * t)); }
    private static float ring(float t, float w, float d) { return t <= 0 ? 0 : (float) (Math.exp(-d * t) * Math.sin(w * t)); }

    // ---- drawing ----

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), letters = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path round = new Path();
    private final RectF outer = new RectF(), inner = new RectF();
    private final float[] advance = new float[5];
    private float total;
    // The camera: a point (px, py) of the stage is seen at (ox, oy), enlarged s times.
    private float px, py, ox, oy, s;

    private float sx(float x) { return ox + (x - px) * s; }
    private float sy(float y) { return oy + (y - py) * s; }

    private void draw(Canvas c, float t, float e) {
        float dot = 1.3f * spring(t - 0.05f, 17, 9) * (1 + 0.35f * hump(seg(t, 0.24f, 0.40f)));
        float world = inOut(seg(t, 0.42f, 0.86f));
        // The standby light stretches into the remote; it reaches further when it leans.
        float grown = spring(t - 0.48f, 17, 9), full = Math.min(1, grown);
        float j = seg(t, 1.90f, 2.20f), jump = j * j * (3 - 2 * j);
        float h = lerp(2 * dot, lerp(32, 40.2f, jump), grown), w = lerp(2 * dot, 9.4f, grown > 1 ? 2 - grown : grown);
        // It starts at each thud, crouches, somersaults and lands leaning between the stems: the N.
        float lift = 1.5f * hump(seg(t, 1.29f, 1.43f)) + 1.2f * hump(seg(t, 1.47f, 1.60f)) + 15 * 4 * j * (1 - j);
        float crouch = 0.08f * hump(seg(t, 0.90f, 1.04f)) + 0.20f * hump(seg(t, 1.72f, 1.92f));
        float land = 0.08f * ring(t - 1.43f, 20, 14) + 0.07f * ring(t - 1.60f, 20, 14) + 0.12f * ring(t - 2.20f, 19, 10);
        float tall = 1 - crouch - land + 0.10f * hump(j);
        float turn = -401.6f * jump + 3.5f * ring(t - 2.20f, 15, 8) + 3 * hump(seg(t, 1.28f, 1.44f)) - 3 * hump(seg(t, 1.46f, 1.62f));
        // Its eye looks up at what falls, left, right, then at you.
        float up = out(seg(t, 0.86f, 0.94f)) * (1 - out(seg(t, 1.24f, 1.32f)));
        float left = out(seg(t, 1.28f, 1.34f)) * (1 - out(seg(t, 1.42f, 1.48f)));
        float right = out(seg(t, 1.44f, 1.50f)) * (1 - out(seg(t, 1.64f, 1.72f)));
        float eye = Math.max(0, spring(t - 0.66f, 18, 9) * (1 + 0.14f * hump(seg(t, 1.28f, 1.46f))));
        float lid = 1 - 0.92f * Math.max(hump(seg(t, 1.70f, 1.80f)), Math.max(hump(seg(t, 0.76f, 0.84f)), hump(seg(t, 2.84f, 2.98f))));
        // The stems give way a little when the remote lands on them.
        float push = ring(t - 2.20f, 16, 8);
        float shake = (ring(t - 1.28f, 60, 14) + ring(t - 1.45f, 60, 14)) * 4 + ring(t - 2.20f, 55, 16) * 3;
        float slide = inOut(seg(t, 2.36f, 2.84f));

        // The remote turns about its middle; standing, its foot is on the floor.
        float half = 14.9f * K, cx = lerp(960, 960 - (2 * half + GAP + total) / 2 + half, slide), cy = 540 + shake;
        double rad = Math.toRadians(turn);
        float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
        float ph = h * tall, pw = w * (1 + (1 - tall) * 0.8f);
        float mid = lerp(24, lerp(38 - ph / 2, 24, jump), full) - lift;
        float eyeX = (-0.7f * up - 1.6f * left + 1.6f * right) * full;
        float eyeY = lerp(0, -h / 2 + 5.83f - 1.2f * up + 0.4f * (left + right), full) * tall;
        px = cx + (eyeX * cos - eyeY * sin) * K;
        py = cy + (mid + eyeX * sin + eyeY * cos - 24) * K;
        // The camera: close while they play, back for the name, then into the eye.
        float fly = (float) Math.exp(Math.log(50) * Math.pow(e, 1.7)), m = inOut(c01(e * 1.5f)), z = lerp(1.45f, 1, slide);
        s = fly * z;
        ox = lerp(960 + (px - 960) * z, 960, m);
        oy = lerp(540 + (py - 540) * z, 540, m);
        float hole = e > 0 ? Math.max(2.73f * eye * K * s, eye < 0.5f ? 48 * e * s : 0) : 0;

        // The ground, with the hole in it that shows the home screen.
        outer.set(0, 0, 1920, 1080);
        inner.set(ox - hole, oy - hole, ox + hole, oy + hole);
        if (hole > 0) {
            // The hole may reach past the screen, and the outer shape must hold it.
            outer.union(inner);
            outer.inset(-2, -2);
        }
        shape(c, 0, hole, world < 1 ? BLACK : GROUND);
        if (world > 0 && world < 1 && hole <= 0) {
            fill.setColor(GROUND);
            c.drawCircle(960, 540, world * 1130, fill);
        }

        float fallLeft = fall(t, 1.02f), fallRight = fall(t, 1.19f);
        if (e < 0.35f) {
            float shade = (1 - seg(t, 2.0f, 2.3f)) * seg(t, 0.55f, 0.7f);
            if (shade > 0) {
                fill.setColor(SHADE);
                fill.setAlpha(Math.round(255 * shade));
                shadow(c, cx, cy, 24, 6 * (1 - lift * 0.035f) * full);
                if (fallLeft > -62) shadow(c, cx, cy, 13.8f, 5.6f * (1 + fallLeft / 62 * 0.75f));
                if (fallRight > -62) shadow(c, cx, cy, 34.2f, 5.6f * (1 + fallRight / 62 * 0.75f));
            }
            // The name comes out from behind the right stem as one word; its last letter leads.
            if (t > 2.44f) {
                c.save();
                c.clipRect(sx(cx + 13.5f * K), 0, 1920, 1080);
                float at = cx + half + GAP;
                for (int i = 0; i < 5; i++) {
                    float delay = i == 0 ? 0.12f : i == 1 ? 0.09f : i == 2 ? 0.06f : i == 3 ? 0.03f : 0;
                    float q = out(seg(t, 2.44f + delay, 2.88f + delay));
                    c.save();
                    c.translate(sx(at - (1 - q) * (total + GAP)), sy(540 + 0.357f * SIZE));
                    c.scale(s, s);
                    c.drawText(NAME, i, i + 1, 0, 0, letters);
                    c.restore();
                    at += advance[i];
                }
                c.restore();
            }
        }
        c.save();
        if (hole > 0) {
            // The left stem stands behind the button, and must not close the hole.
            round.rewind();
            round.addCircle(ox, oy, hole + 1, Path.Direction.CW);
            c.clipOutPath(round);
        }
        stem(c, cx, cy, 13.8f, -push, fallLeft, t - 1.28f);
        stem(c, cx, cy, 34.2f, push, fallRight, t - 1.45f);
        c.restore();

        if (dot <= 0) return;
        c.save();
        c.translate(sx(cx), sy(cy + (mid - 24) * K));
        c.rotate(turn);
        c.scale(K * s, K * s);
        float rr = hole / (K * s), gap = 1.7f * seg(t, 1.95f, 2.2f);
        inner.set(eyeX - rr, eyeY - rr, eyeX + rr, eyeY + rr);
        if (gap > 0) {
            outer.set(-pw / 2 - gap, -ph / 2 - gap, pw / 2 + gap, ph / 2 + gap);
            shape(c, pw / 2 + gap, rr, GROUND);
        }
        outer.set(-pw / 2, -ph / 2, pw / 2, ph / 2);
        shape(c, pw / 2, rr, APRICOT);
        float shut = 1 - c01(e * 5), r = 2.73f * eye;
        fill.setColor(GROUND);
        fill.setAlpha(Math.round(255 * shut));
        if (r > 0 && shut > 0) c.drawOval(eyeX - r, eyeY - r * lid, eyeX + r, eyeY + r * lid, fill);
        fill.setAlpha(255);
        button(c, spring(t - 0.74f, 18, 9), eyeX * 0.45f, (-h / 2 + 12.97f) * tall);
        button(c, spring(t - 0.80f, 18, 9), eyeX * 0.45f, (-h / 2 + 17.2f) * tall);
        c.restore();
    }

    /** Outer, without the round hole of that radius in inner. */
    private void shape(Canvas c, float corner, float hole, int color) {
        fill.setColor(color);
        if (hole <= 0) c.drawRoundRect(outer, corner, corner, fill);
        else if (outer.contains(inner)) c.drawDoubleRoundRect(outer, corner, corner, inner, hole, hole, fill);
    }

    /** How far above the floor a stem is that starts falling then. */
    private static float fall(float t, float from) {
        float f = seg(t, from, from + 0.26f);
        return -62 * (1 - f * f);
    }

    private void stem(Canvas c, float cx, float cy, float x, float push, float fall, float landed) {
        if (fall <= -62) return;
        float tall = 1 - ring(landed, 18, 10) * 0.17f + (landed < 0 ? 0.06f : 0);
        c.save();
        c.translate(sx(cx + (x + 1.3f * push - 24) * K), sy(cy + (14 + fall) * K));
        c.rotate(4 * push);
        c.scale(K * s * (1 + (1 - tall) * 0.8f), K * s * tall);
        fill.setColor(WHITE);
        c.drawRoundRect(-4.3f, -28, 4.3f, 0, 2, 2, fill);
        c.restore();
    }

    private void button(Canvas c, float size, float x, float y) {
        if (size > 0) c.drawCircle(x, y, 1.22f * size, fill);
    }

    private void shadow(Canvas c, float cx, float cy, float x, float w) {
        float y = sy(cy + 15.4f * K), wide = w * K * s, high = 1.05f * K * s, center = sx(cx + (x - 24) * K);
        c.drawOval(center - wide, y - high, center + wide, y + high, fill);
    }
}
