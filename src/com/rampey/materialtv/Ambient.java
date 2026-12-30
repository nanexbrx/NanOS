package com.rampey.materialtv;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What fills the screen while no song does: the pictures of what the highlighted app itself recommends on Android TV,
 * one after another, or the app's logo if it recommends nothing. That goes for any app, also one installed later.
 * Netflix and Google Play publish none there, so their public pages stand in. Each app's first picture is fetched ahead and kept on the TV, so it is there the moment it is needed.
 */
final class Ambient {
    interface Listener {
        void onAmbient();
    }

    private static final class Pick {
        String title, art, source = "";
        boolean film;
    }

    private static final class Picks {
        final List<Pick> list = new ArrayList<>();
        long readAt;
        boolean chart;
    }

    private static final long SETTLE_MS = 120, PATIENCE_MS = 4000, EACH_MS = 12_000, FRESH_MS = 10 * 60_000;
    private static final int MOST = 5;
    /** Not in the public SDK, though any app may ask for it. */
    private static final String NETFLIX = "com.netflix.ninja", TCL_CHANNEL = "com.tcl.waterfall.overseas", BROWSE_HERE = "com.tcl.browser",
            PLAY_STORE = "com.android.vending", PLAY_GAMES = "com.google.android.play.games";
    private static final long CHART_MS = 6 * 3_600_000L;
    static final String LISTINGS = "android.permission.READ_TV_LISTINGS";

    /** The app now on screen; null until one was highlighted. */
    AppStore.App app;
    /** True while the app's picture is on its way: what is on screen stays until it can take over at once. */
    boolean waiting;
    /** When the app was highlighted, for the log. */
    long since;
    /** A recommendation's picture and title, or null while only the app's logo shows. */
    Bitmap picture;
    String title = "";
    /** Where it comes from, when not simply the highlighted app. */
    String source = "";
    private String art;

    private final Context context;
    private final Handler handler;
    private final Executor network;
    private final Listener listener;
    private final Map<String, Picks> known = new HashMap<>();
    private final File folder;
    private final Deque<String> ahead = new ArrayDeque<>();
    private boolean fetching;
    // fresh: the highlighted app has not been drawn yet.
    private boolean running, recommend, fresh;
    private volatile int request;

    Ambient(Context context, Handler handler, Executor network, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.network = network;
        this.listener = listener;
        folder = new File(context.getCacheDir(), "ambient");
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(LISTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Runs only while home is what the viewer sees and no song has the screen. */
    void run(boolean on, boolean recommendations) {
        if (on == running && recommendations == recommend) return;
        boolean dropped = recommend && !recommendations && picture != null;
        running = on;
        recommend = recommendations;
        request++;
        if (dropped) { clear(); fresh = true; }
        waiting = fresh && expects();
        if (on && app != null) later(request, SETTLE_MS, this::begin);
        if (on) handler.postDelayed(this::fetchAhead, 3000);
    }

    void highlight(AppStore.App next) {
        if (app != null && app.key.equals(next.key)) { app = next; return; }
        app = next;
        since = SystemClock.elapsedRealtime();
        clear();
        fresh = true;
        waiting = expects();
        request++;
        // Wait until the highlight rests, so running along the dock draws nothing in between.
        if (running) later(request, SETTLE_MS, this::begin);
    }

    /** Whether the app may have a picture. Its logo is shown only once it turns out to have none. */
    private boolean expects() {
        if (!recommend || app == null || app.key.contains(":")) return false;
        Picks have = known.get(app.key);
        return have == null || !have.list.isEmpty() || !current(have) || file(app.key).exists();
    }

    private void begin() {
        waiting = fresh && expects();
        if (!waiting) { settle(); recommendations(art); return; }
        int id = request;
        String pkg = app.key;
        // The kept picture first; only without one does the screen have to wait for the network, and never for long.
        later(id, PATIENCE_MS, this::settle);
        network.execute(() -> {
            Kept kept = id == request ? kept(file(pkg)) : null;
            handler.post(() -> {
                if (id != request || !running) return;
                if (kept != null) put(kept.picture, kept.art, kept.title, kept.source);
                recommendations(kept == null ? null : kept.art);
            });
        });
    }

    private void put(Bitmap b, String address, String name, String from) {
        picture = b;
        art = address;
        title = name;
        source = from;
        waiting = fresh = false;
        listener.onAmbient();
    }

    /** No picture, or not soon enough: the app's logo. */
    private void settle() {
        if (!fresh) return;
        waiting = fresh = false;
        listener.onAmbient();
    }

    private void clear() {
        picture = null;
        art = null;
        title = source = "";
    }

    private void later(int id, long ms, Runnable r) {
        handler.postDelayed(() -> { if (id == request && running) r.run(); }, ms);
    }

    private static boolean current(Picks p) {
        return SystemClock.elapsedRealtime() - p.readAt < (p.chart ? CHART_MS : FRESH_MS);
    }

    /** @param shown the picture already on screen, which then gets its full turn before the next one */
    private void recommendations(String shown) {
        String pkg = app.key;
        if (!recommend || pkg.contains(":")) return;
        Picks have = known.get(pkg);
        if (have != null && current(have)) { go(have.list, shown); return; }
        int id = request;
        network.execute(() -> {
            Picks read = read(pkg);
            handler.post(() -> {
                known.put(pkg, read);
                if (id == request && running) go(read.list, shown);
            });
            keepFirst(pkg, read);
        });
    }

    private void go(List<Pick> list, String shown) {
        if (list.isEmpty()) { settle(); return; }
        if (shown == null) { show(list, 0, 0); return; }
        int next = 0;
        for (int i = 0; i < list.size(); i++) if (list.get(i).art.equals(shown)) next = i + 1;
        int from = next;
        if (list.size() > 1 || next == 0) later(request, EACH_MS, () -> show(list, from, 0));
    }

    /** Goes through the list once and comes to rest on the first, so a TV left on home is not kept busy. */
    private void show(List<Pick> list, int i, int failed) {
        if (failed >= list.size()) settle();
        if (list.isEmpty() || failed >= list.size() || i > list.size()) return;
        Pick p = list.get(i % list.size());
        int id = request;
        network.execute(() -> {
            Bitmap b = fit(load(p.art));
            handler.post(() -> {
                if (id != request || !running) return;
                if (b == null) { show(list, i + 1, failed + 1); return; }
                put(b, p.art, p.title, p.source);
                if (list.size() > 1 && i < list.size()) later(id, EACH_MS, () -> show(list, i + 1, 0));
            });
        });
    }

    // ---- pictures kept on the TV, one per app ----

    private static final class Kept {
        String art, title, source;
        Bitmap picture;
    }

    private File file(String pkg) { return new File(folder, pkg); }

    /** The apps on the dock and in the grid, in their order. */
    void expect(List<AppStore.App> apps) {
        ahead.clear();
        // An app that is new here comes first; what is known of the others can wait.
        for (AppStore.App a : apps) if (!a.key.contains(":") && !known.containsKey(a.key)) ahead.add(a.key);
        for (AppStore.App a : apps) if (!a.key.contains(":") && known.containsKey(a.key)) ahead.add(a.key);
        handler.postDelayed(this::fetchAhead, 3000);
    }

    /** One app at a time and only while home is idle, so neither memory nor the network notices. */
    private void fetchAhead() {
        if (fetching || !running || !recommend || ahead.isEmpty()) return;
        String pkg = ahead.poll();
        Picks have = known.get(pkg);
        fetching = true;
        network.execute(() -> {
            Picks read = have != null && current(have) ? have : read(pkg);
            keepFirst(pkg, read);
            handler.post(() -> {
                fetching = false;
                known.put(pkg, read);
                handler.postDelayed(this::fetchAhead, 200);
            });
        });
    }

    private synchronized void keepFirst(String pkg, Picks read) {
        File f = file(pkg);
        if (read.list.isEmpty()) {
            // An app that stopped recommending; a public page may only be out of reach for now.
            if (!pkg.equals(NETFLIX) && !pkg.equals(PLAY_STORE) && !pkg.equals(PLAY_GAMES)) f.delete();
            return;
        }
        for (Pick p : read.list) {
            Kept old = head(f);
            if (old != null && p.art.equals(old.art)) return;
            Bitmap b = fit(load(p.art));
            if (b == null) continue;
            File part = new File(folder, pkg + ".part");
            folder.mkdirs();
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(part)))) {
                out.writeUTF(p.art);
                out.writeUTF(p.title);
                out.writeUTF(p.source);
                b.compress(Bitmap.CompressFormat.JPEG, 88, out);
            } catch (IOException | RuntimeException full) {
                part.delete();
                return;
            }
            if (!part.renameTo(f)) part.delete();
            return;
        }
    }

    private static Kept head(File f) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) { return head(in); }
        catch (IOException none) { return null; }
    }

    private static Kept head(DataInputStream in) throws IOException {
        Kept k = new Kept();
        k.art = in.readUTF();
        k.title = in.readUTF();
        k.source = in.readUTF();
        return k;
    }

    private static Kept kept(File f) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            Kept k = head(in);
            k.picture = BitmapFactory.decodeStream(in);
            return k.picture == null ? null : k;
        } catch (IOException none) { return null; }
    }

    /** For the moment after a start, before any app is highlighted. Reads storage. */
    Bitmap opening(String pkg) {
        Kept k = pkg.isEmpty() ? null : kept(file(pkg));
        return k == null ? null : k.picture;
    }

    // ---- where recommendations come from ----

    private Picks read(String pkg) {
        Picks out = published(pkg);
        if (!out.list.isEmpty()) return out;
        // These publish nothing on this TV, so show what is popular there instead.
        if (pkg.equals(NETFLIX)) return netflixChart();
        if (pkg.equals(PLAY_STORE) || pkg.equals(PLAY_GAMES)) return playGames();
        if (pkg.equals(TCL_CHANNEL)) {
            out = published(BROWSE_HERE);
            out.list.removeIf(p -> !p.film);
            for (Pick p : out.list) p.source = "Film populer dari TCL BrowseHere";
        }
        return out;
    }

    private static final Pattern CHART = Pattern.compile("\"storyArt\":\\{.{0,600}?\"url\":\"(https:[^\"]+)\".{0,300}?\"top10Video\":\\{.{0,80}?\"title\":\"([^\"]+)\"");

    /** Netflix's own public Top 10 page. Nothing about the viewer is sent. */
    private static Picks netflixChart() {
        Picks out = new Picks();
        out.readAt = SystemClock.elapsedRealtime();
        boolean here = java.util.TimeZone.getDefault().getRawOffset() >= 7 * 3_600_000
                && java.util.Arrays.asList("Asia/Jakarta", "Asia/Pontianak", "Asia/Makassar", "Asia/Jayapura").contains(java.util.TimeZone.getDefault().getID());
        try {
            Matcher m = CHART.matcher(page("https://www.netflix.com/tudum/top10" + (here ? "/indonesia" : "")));
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (out.list.size() < MOST && m.find()) {
                Pick p = new Pick();
                p.art = plain(m.group(1));
                p.title = plain(m.group(2));
                p.source = here ? "Top 10 Netflix di Indonesia" : "Top 10 Netflix";
                if (seen.add(p.title)) out.list.add(p);
            }
        } catch (java.io.IOException | RuntimeException offline) {
            // The app's logo remains.
        }
        out.chart = !out.list.isEmpty();
        return out;
    }

    private static String page(String address) throws IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
        c.setConnectTimeout(7000);
        c.setReadTimeout(15000);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream page = new java.io.ByteArrayOutputStream(1 << 21);
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) > 0 && page.size() < 6 << 20) page.write(buffer, 0, n);
            return page.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static final Pattern GAME = Pattern.compile("\\[\\[\"[A-Za-z][\\w.]+\",7\\],\\[null,2,\\[512,512\\]");
    private static final Pattern GAME_TITLE = Pattern.compile("\\]\\],\"((?:[^\"\\\\]|\\\\.){1,80})\",");
    private static final Pattern GAME_ART = Pattern.compile("\\[500,1024\\],\\[null,null,\"(https://play-lh[^\"]+)\"");

    /** The games for TV on Google Play's public page. Its page of apps shows mostly bare logos, so both apps get games. */
    private static Picks playGames() {
        Picks out = new Picks();
        out.readAt = SystemClock.elapsedRealtime();
        try {
            String page = page("https://play.google.com/store/games?device=tv&hl=" + java.util.Locale.getDefault().toLanguageTag());
            List<Integer> starts = new ArrayList<>();
            Matcher m = GAME.matcher(page);
            while (m.find()) starts.add(m.start());
            starts.add(page.length());
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i + 1 < starts.size() && out.list.size() < MOST; i++) {
                String one = page.substring(starts.get(i), starts.get(i + 1));
                Matcher name = GAME_TITLE.matcher(one), art = GAME_ART.matcher(one);
                if (!name.find() || !art.find()) continue;
                Pick p = new Pick();
                p.title = plain(name.group(1));
                p.art = art.group(1) + "=w1280";
                p.source = "Game TV di Google Play";
                if (seen.add(p.title)) out.list.add(p);
            }
        } catch (IOException | RuntimeException offline) {
            // The app's logo remains.
        }
        out.chart = !out.list.isEmpty();
        return out;
    }

    /** Undoes the page's \\x2F and \\u002F. */
    private static String plain(String s) {
        Matcher m = Pattern.compile("\\\\(?:x([0-9A-Fa-f]{2})|u([0-9A-Fa-f]{4}))").matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2), 16))));
        return m.appendTail(out).toString();
    }

    private Picks published(String pkg) {
        Picks out = new Picks();
        if (!allowed(context)) return out;
        out.readAt = SystemClock.elapsedRealtime();
        Uri from = TvContract.PreviewPrograms.CONTENT_URI.buildUpon().appendQueryParameter("package", pkg).build();
        String[] columns = {TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME, TvContract.PreviewPrograms.COLUMN_TITLE,
                TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
                TvContract.PreviewPrograms.COLUMN_INTENT_URI};
        try (Cursor c = context.getContentResolver().query(from, columns, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String art = TextUtils.isEmpty(c.getString(2)) ? c.getString(3) : c.getString(2);
                if (!pkg.equals(c.getString(0)) || TextUtils.isEmpty(c.getString(1)) || TextUtils.isEmpty(art)) continue;
                Pick p = new Pick();
                p.title = c.getString(1);
                p.art = art;
                // BrowseHere mixes films with news and plain site logos; the films have the pictures worth showing.
                p.film = pkg.equals(BROWSE_HERE) && c.getString(4) != null && c.getString(4).contains("/MediaDetail");
                out.list.add(p);
            }
            boolean films = false;
            for (Pick p : out.list) films |= p.film;
            if (films) out.list.removeIf(p -> !p.film);
            while (out.list.size() > MOST) out.list.remove(out.list.size() - 1);
        } catch (RuntimeException unavailable) {
            // This TV keeps recommendations to Google TV; the app's logo remains.
        }
        return out;
    }

    /** No larger than the screen's own picture, to spare the TV's memory. */
    private static Bitmap fit(Bitmap b) {
        if (b == null || b.getWidth() <= Backdrop.W) return b;
        return Bitmap.createScaledBitmap(b, Backdrop.W, Math.max(1, b.getHeight() * Backdrop.W / b.getWidth()), true);
    }

    private Bitmap load(String art) {
        Uri uri = Uri.parse(art);
        if ("https".equals(uri.getScheme())) return Media.download(art);
        if (!"content".equals(uri.getScheme()) && !"android.resource".equals(uri.getScheme())) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
            o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / 1000);
            o.inJustDecodeBounds = false;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) { return BitmapFactory.decodeStream(in, null, o); }
        } catch (java.io.IOException | RuntimeException unreadable) {
            return null;
        }
    }
}
