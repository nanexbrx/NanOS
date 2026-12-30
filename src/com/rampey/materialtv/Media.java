package com.rampey.materialtv;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Follows whichever app is playing. When its session ends (YouTube stops as soon as you leave it) the last song stays
 * for six hours, paused where it was, and Play goes back to it the most direct way its app allows.
 */
final class Media {
    interface Listener {
        /** A different song (or none, when title is null). Artwork may follow later through onArt. */
        void onSong();
        void onArt();
        void onState();
    }

    private static final long REMEMBER_MS = 6 * 3_600_000L;
    private static final long LATE_MS = 15_000, GAP_MS = 1200;
    private static final int MAX_ART_BYTES = 8 * 1024 * 1024;

    String title, artist, pkg;
    Bitmap art;
    long durationMs;
    boolean playing;

    private final Context context;
    private final Handler handler;
    private final Executor worker;
    private final Listener listener;
    private MediaSessionManager sessions;
    private MediaController controller;
    /** The viewer paused a song that plays on another device, which its app does not report. */
    private boolean held;
    private boolean listening, active;
    private long stoppedAt;
    private String item, mediaId, mediaUri, artRequested;
    private PendingIntent sessionActivity;
    private long position, updatedAt, heldAt;
    private float speed;

    private final Runnable reread = this::read;
    private final Runnable gapOver;
    private final Runnable forget = this::forget;
    private final Runnable checkPlaying = () -> { if (!playing) openApp(); };

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { read(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { read(); }
        @Override public void onSessionDestroyed() { pick(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener changed = list -> pick();

    Media(Context context, Handler handler, Executor worker, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.worker = worker;
        this.listener = listener;
        gapOver = listener::onState;
    }

    private void forget() {
        title = artist = pkg = item = mediaId = mediaUri = null;
        art = null;
        sessionActivity = null;
        playing = false;
        listener.onSong();
    }

    /** False when notification access, which Android requires for this, has not been granted. */
    boolean start() {
        try {
            if (sessions == null) sessions = context.getSystemService(MediaSessionManager.class);
            if (!listening) {
                sessions.addOnActiveSessionsChangedListener(changed, component());
                listening = true;
            }
            pick();
        } catch (SecurityException notGranted) {
            listening = false;
        }
        return listening;
    }

    boolean allowed() {
        return listening;
    }

    /** Playing now. A gap of a moment, as between two songs, does not count as an end. */
    boolean live() {
        return active && title != null && (playing || SystemClock.elapsedRealtime() - stoppedAt < GAP_MS);
    }

    private void setPlaying(boolean on) {
        if (playing && !on) {
            stoppedAt = SystemClock.elapsedRealtime();
            handler.removeCallbacks(gapOver);
            handler.postDelayed(gapOver, GAP_MS + 50);
        }
        playing = on;
    }

    void stop() {
        if (listening) sessions.removeOnActiveSessionsChangedListener(changed);
        listening = false;
        if (controller != null) controller.unregisterCallback(callback);
        controller = null;
        handler.removeCallbacks(forget);
        handler.removeCallbacks(checkPlaying);
        handler.removeCallbacks(reread);
        handler.removeCallbacks(gapOver);
    }

    /**
     * Spotify playing on another device (Connect) keeps a session here with the song, but reports no state for it, only
     * where the song was when it began.
     */
    private static boolean elsewhere(MediaController c, PlaybackState s) {
        return s != null && s.getState() == PlaybackState.STATE_NONE && s.getLastPositionUpdateTime() > 0
                && c.getPlaybackInfo() != null
                && c.getPlaybackInfo().getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE;
    }

    private ComponentName component() {
        return new ComponentName(context, MediaListener.class);
    }

    private void pick() {
        if (!listening) return;
        MediaController best = null;
        boolean bestPlaying = false;
        try {
            for (MediaController c : sessions.getActiveSessions(component())) {
                if (c.getMetadata() == null) continue;
                PlaybackState s = c.getPlaybackState();
                boolean on = s != null && s.getState() == PlaybackState.STATE_PLAYING;
                boolean away = elsewhere(c, s);
                if (best == null || on && !bestPlaying || away && !bestPlaying && !elsewhere(best, best.getPlaybackState())) {
                    best = c;
                    bestPlaying = on;
                }
            }
        } catch (SecurityException revoked) {
            best = null;
        }
        // Each call hands out new controller objects; keep ours while it is the same session, so exactly one callback
        // stays registered.
        boolean same = controller != null && best != null && best.getSessionToken().equals(controller.getSessionToken());
        if (!same) {
            if (controller != null) controller.unregisterCallback(callback);
            controller = best;
            if (best != null) best.registerCallback(callback, handler);
        }
        read();
    }

    private void read() {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        PlaybackState s = controller == null ? null : controller.getPlaybackState();
        int state = s == null ? PlaybackState.STATE_NONE : s.getState();
        boolean on = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
        boolean away = m != null && controller != null && elsewhere(controller, s);
        handler.removeCallbacks(reread);
        CharSequence name = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        boolean usable = !TextUtils.isEmpty(name) && (on || state == PlaybackState.STATE_PAUSED
                || away || state == PlaybackState.STATE_SKIPPING_TO_NEXT || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS);
        long length = m == null ? 0 : Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
        long since = s == null ? 0 : s.getLastPositionUpdateTime();
        if (usable && away) {
            // The song and its position arrive separately; a song that has just changed cannot be over yet.
            long left = (length > 0 ? length : 600_000) + LATE_MS - s.getPosition() - (SystemClock.elapsedRealtime() - since);
            boolean changedNow = active && title != null && !name.toString().equals(title);
            if (left <= 0 && changedNow) {
                since = SystemClock.elapsedRealtime();
                left = (length > 0 ? length : 600_000) + LATE_MS;
            }
            // No new song long after this one should have ended: it was paused or stopped over there.
            if (left <= 0) usable = false; else handler.postDelayed(reread, left + 50);
        }
        if (!usable) {
            boolean ended = active;
            active = false;
            if (ended) freeze();
            return;
        }
        active = true;
        handler.removeCallbacks(forget);

        CharSequence by = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(by)) by = m.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        String from = controller.getPackageName();
        String key = from + "|" + m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) + "|" + name + "|" + by;
        boolean fresh = !key.equals(item);
        if (fresh) heldAt = 0;
        durationMs = length;
        position = s.getPosition();
        updatedAt = since > 0 ? since : SystemClock.elapsedRealtime();
        speed = state == PlaybackState.STATE_PLAYING ? s.getPlaybackSpeed() : 0f;
        if (!away) held = false;
        setPlaying(away ? !held : on);
        if (away) {
            speed = held ? 0f : 1f;
            if (held) position = heldAt;
            else if (since != s.getLastPositionUpdateTime()) position = 0;
        }
        if (fresh) {
            item = key;
            title = name.toString();
            artist = by == null ? "" : by.toString();
            pkg = from;
            art = null;
            artRequested = null;
            sessionActivity = controller.getSessionActivity();
            mediaId = m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
            mediaUri = m.getString(MediaMetadata.METADATA_KEY_MEDIA_URI);
            listener.onSong();
        }
        if (art == null) findArt(m);
        listener.onState();
    }

    private void findArt(MediaMetadata m) {
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON}) {
            Bitmap b = m.getBitmap(k);
            if (b != null) {
                art = b;
                listener.onArt();
                return;
            }
        }
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI}) {
            String uri = m.getString(k);
            if (uri == null || !uri.startsWith("https://")) continue;
            if (uri.equals(artRequested)) return;
            artRequested = uri;
            String wanted = item;
            worker.execute(() -> {
                Bitmap b = download(uri);
                handler.post(() -> {
                    if (b == null || art != null || !wanted.equals(item)) return;
                    art = b;
                    listener.onArt();
                });
            });
            return;
        }
    }

    static Bitmap download(String uri) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(uri).openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(10000);
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_ART_BYTES) return null;
                }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size(), o);
                o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / 1000);
                o.inJustDecodeBounds = false;
                return BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size(), o);
            } finally {
                c.disconnect();
            }
        } catch (Exception offline) {
            return null;
        }
    }

    private void freeze() {
        position = position();
        speed = 0f;
        setPlaying(false);
        handler.removeCallbacks(forget);
        handler.postDelayed(forget, REMEMBER_MS);
        listener.onState();
    }

    /** Where the song is now, run forward from the last report. */
    long position() {
        long at = position + (long) ((SystemClock.elapsedRealtime() - updatedAt) * speed);
        if (durationMs > 0) at = Math.min(at, durationMs);
        return Math.max(0, at);
    }

    void toggle() {
        if (pkg == null) return;
        if (controller != null && active && elsewhere(controller, controller.getPlaybackState())) {
            // Nothing comes back from the other device, not even whether it obeyed. So put the song aside here until
            // Play is pressed, and say where the music itself can be stopped.
            heldAt = position();
            held = !held;
            if (held) {
                controller.getTransportControls().pause();
                android.widget.Toast.makeText(context, "Musiknya diputar di perangkat lain. Kalau belum berhenti, jeda dari perangkat itu.",
                        android.widget.Toast.LENGTH_LONG).show();
            } else controller.getTransportControls().play();
            read();
        } else if (playing && controller != null) {
            controller.getTransportControls().pause();
        } else if (controller != null && active) {
            controller.getTransportControls().play();
        } else if (controller != null && pkg.equals(controller.getPackageName())) {
            // The session came back quietly; if it does not start, open the app instead.
            controller.getTransportControls().play();
            handler.removeCallbacks(checkPlaying);
            handler.postDelayed(checkPlaying, 1500);
        } else {
            openApp();
        }
    }

    void skip(boolean next) {
        if (controller == null || !active) return;
        if (next) controller.getTransportControls().skipToNext();
        else controller.getTransportControls().skipToPrevious();
    }

    /** False when nothing here can be moved. */
    boolean seek(long ms) {
        if (controller == null || !active) return false;
        PlaybackState s = controller.getPlaybackState();
        if (s == null || (s.getActions() & PlaybackState.ACTION_SEEK_TO) == 0) return false;
        controller.getTransportControls().seekTo(Math.max(0, durationMs > 0 ? Math.min(ms, durationMs) : ms));
        return true;
    }

    void openApp() {
        if (pkg == null) return;
        PackageManager pm = context.getPackageManager();
        Intent deep = deepLink();
        if (deep != null && pm.resolveActivity(deep, 0) != null && open(deep)) return;
        if (sessionActivity != null) {
            try {
                sessionActivity.send();
                return;
            } catch (PendingIntent.CanceledException gone) {
                sessionActivity = null;
            }
        }
        Intent app = AppStore.launchIntent(pm, pkg);
        if (app != null) open(app);
    }

    private boolean open(Intent i) {
        try {
            context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    // An 11-character YouTube id, after a known marker in a URL or standing alone. A bare one must hold a digit,
    // capital, '-' or '_', so that an ordinary 11-letter word is not mistaken for an id.
    private static final Pattern IN_URL = Pattern.compile("(?:[?&]v=|youtu\\.be/|/embed/|/v/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])");
    private static final Pattern BARE = Pattern.compile("(?<![A-Za-z0-9_-])(?=[a-z]*[A-Z0-9_-])([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])");

    private Intent deepLink() {
        for (String k : new String[]{mediaUri, mediaId}) {
            if (k == null) continue;
            String uri = null;
            if (k.startsWith("spotify:")) uri = k;
            else if ("com.google.android.youtube.tv".equals(pkg)) {
                Matcher m = (k.contains("://") ? IN_URL : BARE).matcher(k);
                if (m.find()) uri = "https://www.youtube.com/watch?v=" + m.group(1) + "&t=" + position() / 1000;
            }
            if (uri == null && k.startsWith("https://")) uri = k;
            if (uri != null) return new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg);
        }
        return null;
    }
}
