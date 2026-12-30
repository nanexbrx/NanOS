package com.rampey.materialtv;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * NanOS home: the cover of the playing song fills the screen with its lyrics, a glass dock sits at the bottom, and
 * the rest of the apps slide up from below it. The clock opens quick controls.
 */
public class HomeActivity extends Activity implements Media.Listener, ControlCenter.Host, Ambient.Listener {
    private static final int COLS = AppStore.COLUMNS;
    private static final float DOCK_HOME = 785, DOCK_APPS = 60, ROW = 260, TILE_W = 250, TILE_H = 150, STEP = 298, LEFT = 90;

    private final Handler handler = new Handler(Looper.getMainLooper());
    // One lane for pictures and one for everything that waits on the network, so slow lyrics never hold up the glass.
    private final ExecutorService pictures = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newCachedThreadPool();
    private SharedPreferences prefs;
    AppStore store;
    Media media;
    private SettingsPages settings;
    private Ambient ambient;

    private FrameLayout root, home, tileLayer, overlay;
    private BackdropView backdropView;
    private Backdrop backdrop;
    private GlassView dockGlass, clockGlass;
    private FrameLayout clockPill;
    private TextView clockText, tileLabel;
    private ImageView clockIcon;
    private final List<TileView> tiles = new ArrayList<>();
    volatile List<AppStore.App> apps = new ArrayList<>();
    private String appsKey = "";

    private FrameLayout song, pick;
    private TextView pickFrom, pickTitle;
    private boolean songShown;
    private ImageView cover;
    private TextView songTitle, songArtist;
    private LyricsView lyrics;
    private View progress;
    private final List<ImageView> transport = new ArrayList<>();
    private int lyricsRequest, backdropRequest;

    private float scroll;            // 0 home, 1 apps
    private float dockY = DOCK_HOME;
    private ValueAnimator scroller;
    private boolean foreground, appsLoading, appsStale;

    private int moving = -1;
    private List<AppStore.App> beforeMove;

    /** What is open over home, most recent last. */
    private final Deque<Page> pages = new ArrayDeque<>();
    private String ssid = "";
    private boolean online;

    private static final class Page {
        View view;
        ListPanel list;
        ControlCenter controls;
        View returnTo;
        boolean dims;
    }

    // ---- lifecycle ----

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        prefs = getPreferences(MODE_PRIVATE);
        store = new AppStore(this, prefs);
        media = new Media(this, handler, network, this);
        ambient = new Ambient(this, handler, network, this);
        settings = new SettingsPages(this, prefs, store, media);
        build();
        live = this;
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        if (boot != prefs.getInt("nanos_intro_boot", 0)) {
            prefs.edit().putInt("nanos_intro_boot", boot).apply();
            introBoot = true;
            expectIntro(45_000);
        }
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(power, screen);
        refreshBackdrop();
        IntentFilter changes = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        changes.addAction(Intent.ACTION_PACKAGE_REMOVED);
        changes.addAction(Intent.ACTION_PACKAGE_CHANGED);
        changes.addDataScheme("package");
        registerReceiver(packages, changes);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        cm.registerDefaultNetworkCallback(connection, handler);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        playIntro();
        tick.run();
        loadApps();
        media.start();
        onSong();
        CctvSession.check(this);
        grantWish();
        TvInputManager inputs = getSystemService(TvInputManager.class);
        if (inputs != null) inputs.registerCallback(inputChanges, handler);
        refreshPages();
    }

    @Override protected void onPause() {
        super.onPause();
        // Nothing runs behind another app except the media callback, which remembers the last song.
        foreground = false;
        runAmbient();
        handler.removeCallbacks(tick);
        handler.removeCallbacks(followLyrics);
        if (moving >= 0) endMove(false);
        TvInputManager inputs = getSystemService(TvInputManager.class);
        if (inputs != null) inputs.unregisterCallback(inputChanges);
    }

    @Override protected void onStop() {
        super.onStop();
        if (cameras != null) cameras.releaseSoon();
    }

    @Override protected void onDestroy() {
        if (live == this) live = null;
        if (cameras != null) cameras.release();
        media.stop();
        unregisterReceiver(packages);
        unregisterReceiver(power);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(connection);
        handler.removeCallbacksAndMessages(null);
        pictures.shutdown();
        network.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        home();
    }

    // ---- the opening when the TV turns on ----

    private Intro intro;
    private View curtain;
    private long introUntil;
    private boolean introBoot;
    private int introTries;

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                // One cut off by the power button makes way for the next one.
                endIntro();
                introBoot = false;
                expectIntro(Long.MAX_VALUE / 2);
            } else if (introUntil > 0) {
                // Only when the TV wakes on this screen, not when Home is pressed an hour later.
                expectIntro(6000);
                if (foreground) playIntro();
            }
        }
    };

    /** Darkens this screen at once, so it is not seen before the opening. */
    private void expectIntro(long forMs) {
        if (!prefs.getBoolean("nanos_intro", true) || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        introUntil = SystemClock.elapsedRealtime() + forMs;
        handler.removeCallbacks(introLate);
        if (forMs < 60_000) handler.postDelayed(introLate, forMs);
        if (curtain != null) return;
        curtain = new View(this);
        curtain.setBackgroundColor(0xFF0B0807);
        root.addView(curtain, Ui.fill());
    }

    private final Runnable introLate = () -> { if (intro == null) endIntro(); };

    private void playIntro() {
        if (introUntil == 0 || intro != null || !getSystemService(android.os.PowerManager.class).isInteractive()) return;
        if (SystemClock.elapsedRealtime() > introUntil) { endIntro(); return; }
        boolean sound = prefs.getBoolean("nanos_intro_sound", true) && !getSystemService(android.media.AudioManager.class).isMusicActive();
        Intro[] self = new Intro[1];
        Intro now = self[0] = new Intro(this, sound, introBoot, new Intro.Events() {
            @Override public void introShown() { if (intro == self[0]) dropCurtain(); }
            // Whatever goes wrong, the home screen must not stay hidden.
            @Override public void introStarted() { handler.postDelayed(self[0]::skip, 9000); }
            @Override public void introEnded(boolean complete) { if (intro == self[0]) { if (complete) endIntro(); else introCutOff(); } }
        });
        intro = now;
        root.addView(now, Ui.fill());
        handler.postDelayed(() -> { if (intro == now) endIntro(); }, 26_000);
    }

    /** Another screen came over it, as the stock home screen does after a boot: it starts again when this one is back. */
    private void introCutOff() {
        long left = introUntil - SystemClock.elapsedRealtime();
        if (left <= 0 || ++introTries > 3) { endIntro(); return; }
        root.removeView(intro);
        intro = null;
        expectIntro(left);
        if (foreground) playIntro();
    }

    private void endIntro() {
        introUntil = 0;
        introTries = 0;
        dropCurtain();
        if (intro == null) return;
        root.removeView(intro);
        intro = null;
    }

    private void dropCurtain() {
        if (curtain == null) return;
        root.removeView(curtain);
        curtain = null;
    }

    void showIntro() {
        introBoot = false;
        expectIntro(4000);
        playIntro();
    }

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };
    private final TvInputManager.TvInputCallback inputChanges = new TvInputManager.TvInputCallback() {
        @Override public void onInputAdded(String id) { loadApps(); }
        @Override public void onInputRemoved(String id) { loadApps(); }
        @Override public void onInputUpdated(String id) { loadApps(); }
    };
    // Asking for location info is what lets Android include the network's name, if that permission was granted.
    private final ConnectivityManager.NetworkCallback connection =
            new ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) {
            online = true;
            Object info = caps.getTransportInfo();
            String name = info instanceof WifiInfo ? ((WifiInfo) info).getSSID() : null;
            boolean known = !TextUtils.isEmpty(name) && !name.contains("<unknown");
            ssid = known ? name.replace("\"", "") : caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "Ethernet" : "Terhubung";
            refreshPages();
        }
        @Override public void onLost(Network n) {
            online = false;
            refreshPages();
        }
    };

    // ---- building ----

    private void build() {
        root = Ui.layer(this);
        backdropView = new BackdropView(this);
        root.addView(backdropView, Ui.fill());
        home = Ui.layer(this);
        root.addView(home, Ui.fill());
        mark = Ui.layer(this);
        home.addView(mark, Ui.fill());
        buildPick();
        buildSong();

        tileLayer = Ui.layer(this);
        dockGlass = new GlassView(this, 45, DOCK_HOME, 1830, 229, 66, 0.10f, 0.06f);
        Ui.put(tileLayer, dockGlass, 45, 0, 1830, 229);
        tileLabel = Ui.text(this, "", 28, 0xFFFFFFFF, 560);
        tileLabel.setGravity(Gravity.CENTER);
        Ui.put(tileLayer, tileLabel, 0, 0, STEP + 60, 40);
        // Tall enough for every row, so nothing below the first screen is skipped when drawing.
        home.addView(tileLayer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.p(1080)));

        clockPill = Ui.layer(this);
        clockPill.setFocusable(true);
        clockPill.setClickable(true);
        clockPill.setDefaultFocusHighlightEnabled(false);
        clockPill.setContentDescription("Jam, buka kontrol cepat");
        clockPill.setOnClickListener(v -> openControls());
        clockGlass = new GlassView(this, 1690, 53, 179, 65, 32, 0.45f, 0.16f);
        clockPill.addView(clockGlass, Ui.fill());
        clockText = Ui.text(this, "", 28, 0xFFFFFFFF, 600);
        clockText.setGravity(Gravity.CENTER);
        Ui.put(clockPill, clockText, 10, 0, 112, 65);
        clockIcon = new ImageView(this);
        clockIcon.setImageResource(R.drawable.ic_controls);
        Ui.put(clockPill, clockIcon, 122, 13, 39, 39);
        clockPill.setOnFocusChangeListener((v, on) -> {
            clockGlass.setLit(on ? 1f : 0f);
            clockText.setTextColor(on ? 0xFF1B1D22 : 0xFFFFFFFF);
            clockIcon.setColorFilter(on ? 0xFF1B1D22 : 0xFFFFFFFF);
            v.animate().scaleX(on ? 1.08f : 1f).scaleY(on ? 1.08f : 1f).setInterpolator(Ui.EASE).setDuration(155).start();
        });
        Ui.put(home, clockPill, 1690, 53, 179, 65);

        overlay = Ui.layer(this);
        root.addView(overlay, Ui.fill());
        setContentView(root);
        place(DOCK_HOME, 0);
    }

    /** The name of the recommendation whose picture fills the screen. */
    private void buildPick() {
        pick = Ui.layer(this);
        pickFrom = Ui.text(this, "", 26, 0xCCFFFFFF, 560);
        Ui.put(pick, pickFrom, LEFT, 0, 1100, 36);
        pickTitle = Ui.text(this, "", 50, 0xFFFFFFFF, 700);
        Ui.put(pick, pickTitle, LEFT, 36, 1300, 68);
        for (TextView t : new TextView[]{pickFrom, pickTitle}) t.setShadowLayer(Ui.p(10), 0, Ui.p(2), 0x90000000);
        pickFrom.setAlpha(0f);
        pickTitle.setAlpha(0f);
        home.addView(pick, Ui.fill());
    }

    private void buildSong() {
        song = Ui.layer(this);
        song.setVisibility(View.GONE);
        lyrics = new LyricsView(this);
        Ui.put(song, lyrics, LEFT, 90, 1180, 510);
        lyrics.setTextSize(lyricSize());

        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable round = new GradientDrawable();
        round.setCornerRadius(Ui.p(18));
        round.setColor(0x33FFFFFF);
        cover.setBackground(round);
        cover.setClipToOutline(true);
        Ui.put(song, cover, LEFT, 630, 110, 110);
        songTitle = Ui.text(this, "", 34, 0xFFFFFFFF, 700);
        Ui.put(song, songTitle, 226, 626, 800, 46);
        songArtist = Ui.text(this, "", 26, 0xCCFFFFFF, 500);
        Ui.put(song, songArtist, 226, 673, 800, 36);
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(Ui.p(3));
        track.setColor(0x4DFFFFFF);
        View rail = new View(this);
        rail.setBackground(track);
        Ui.put(song, rail, 226, 730, 620, 6);
        progress = new View(this);
        GradientDrawable bar = new GradientDrawable();
        bar.setCornerRadius(Ui.p(3));
        bar.setColor(0xF2FFFFFF);
        progress.setBackground(bar);
        Ui.put(song, progress, 226, 730, 6, 6);

        int[] icons = {R.drawable.ic_prev, R.drawable.ic_play, R.drawable.ic_next};
        String[] names = {"Lagu sebelumnya", "Putar atau jeda", "Lagu berikutnya"};
        for (int i = 0; i < 3; i++) {
            ImageView b = new ImageView(this);
            b.setImageResource(icons[i]);
            int pad = Ui.p(24);
            b.setPadding(pad, pad, pad, pad);
            b.setFocusable(true);
            b.setClickable(true);
            b.setDefaultFocusHighlightEnabled(false);
            b.setContentDescription(names[i]);
            int which = i;
            b.setOnClickListener(v -> { if (which == 1) media.toggle(); else media.skip(which == 2); });
            b.setOnFocusChangeListener((v, on) -> styleTransport(b, on));
            styleTransport(b, false);
            transport.add(b);
            Ui.put(song, b, 1560 + i * 96, 645, 80, 80);
        }
        home.addView(song, Ui.fill());
    }

    private void styleTransport(ImageView b, boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(on ? 0xFFFAFAF8 : 0x33FFFFFF);
        b.setBackground(d);
        b.setColorFilter(on ? 0xFF1B1D22 : 0xFFFFFFFF);
        b.animate().scaleX(on ? 1.12f : 1f).scaleY(on ? 1.12f : 1f).setInterpolator(Ui.EASE).setDuration(155).start();
    }

    // ---- backdrop ----

    /** The logo of an app without recommendations. The layer moves with the grid, the picture in it fades. */
    private FrameLayout mark;
    private static final float MARK_Y = 400;

    private void showMark(android.graphics.Bitmap logo) {
        for (int i = 0; i < mark.getChildCount(); i++) {
            View old = mark.getChildAt(i);
            old.animate().alpha(0f).setDuration(200).withEndAction(() -> mark.removeView(old)).start();
        }
        if (logo == null) return;
        ImageView v = new ImageView(this);
        v.setImageBitmap(logo);
        float w = logo.getWidth() * 1.5f, h = logo.getHeight() * 1.5f;
        Ui.put(mark, v, 960 - w / 2, MARK_Y - h / 2, w, h);
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(350).start();
    }

    /** Above the dock on the home screen, below the last row of the grid, and gone where that leaves no room. */
    private void placeMark(float y, float amount) {
        float under = y + 40 + Math.max(0, (apps.size() - 1) / COLS) * ROW + TILE_H + 75, room = 1080 - under;
        mark.setPivotX(960 * Ui.scale);
        mark.setPivotY(MARK_Y * Ui.scale);
        float small = Math.max(0.1f, Math.min(1f, (room - 40) / 405));
        mark.setScaleX(1 + (small - 1) * amount);
        mark.setScaleY(1 + (small - 1) * amount);
        mark.setTranslationY((under + room / 2 - MARK_Y) * amount * Ui.scale);
        mark.setAlpha(room < 170 ? Math.max(0f, 1f - amount * 1.8f) : 1f);
    }

    private boolean posterOn() { return prefs.getBoolean("nanos_poster", true); }
    private int sharpness() { return prefs.getInt("nanos_sharpness", 0); }
    int dim() { return prefs.getInt("nanos_dim", 20); }
    private boolean lyricsOn() { return prefs.getBoolean("nanos_lyrics", true); }
    private int lyricStep() { return prefs.getInt("nanos_lyric_size", 1); }
    private float lyricSize() { return new float[]{44, 54, 66}[lyricStep()]; }

    void refreshBackdrop() {
        int id = ++backdropRequest;
        boolean follow = followsApp() && ambient.app != null;
        // The app's picture is about to arrive: go straight to it, without its logo in between.
        if (follow && ambient.waiting && backdrop != null) { caption("", ""); return; }
        String opening = followsApp() && (!follow || ambient.waiting) && prefs.getBoolean("nanos_recommend", true) ? prefs.getString("nanos_last_pick", "") : "";
        if (follow && !ambient.waiting) {
            // What the next start opens with.
            String last = ambient.picture != null ? ambient.app.key : "";
            if (!last.equals(prefs.getString("nanos_last_pick", ""))) prefs.edit().putString("nanos_last_pick", last).apply();
        }
        int fade = follow ? 350 : 900;
        android.graphics.Bitmap art = follow ? ambient.picture : posterOn() && media.title != null ? media.art : null;
        AppStore.App plain = follow ? ambient.app : null;
        String title = follow ? ambient.title : "", from = !follow ? "" : ambient.source.isEmpty() ? "Rekomendasi " + ambient.app.label : ambient.source;
        caption("", "");
        // The blur setting is for reading lyrics; without a song on screen the picture is never blurred.
        int sharp = followsApp() ? Backdrop.NO_BLUR : sharpness(), dark = dim();
        pictures.execute(() -> {
            Backdrop made = null;
            android.graphics.Bitmap use = art != null || opening.isEmpty() ? art : ambient.opening(opening);
            if (use != null) {
                try {
                    made = Backdrop.fromArt(use, sharp, dark);
                } catch (RuntimeException recycled) {
                    // The player took its picture back; keep the plain scene.
                }
            }
            AppStore.Logo logo = made == null && plain != null ? store.logo(plain) : null;
            Backdrop next = made != null ? made : logo != null ? Backdrop.plain(logo.color) : Backdrop.evening();
            handler.post(() -> {
                if (id != backdropRequest || isDestroyed()) return;
                backdrop = next;
                backdropView.show(next, fade);
                showMark(logo == null ? null : logo.picture);
                if (follow) android.util.Log.i("NanOS", "latar " + ambient.app.key + ": " + (art != null ? "gambar" : "logo") + " setelah " + (android.os.SystemClock.elapsedRealtime() - ambient.since) + " ms");
                caption(from, title);
                dockGlass.setBackdrop(next, pictures);
                clockGlass.setBackdrop(next, pictures);
                for (Page p : pages) frost(p);
            });
        });
    }

    /** With no song playing the screen belongs to the highlighted app; a paused or remembered one keeps only its small card. */
    private boolean followsApp() { return prefs.getBoolean("nanos_follow_app", true) && !media.live(); }

    private void runAmbient() {
        ambient.run(foreground && pages.isEmpty() && moving < 0 && followsApp(), prefs.getBoolean("nanos_recommend", true));
    }

    @Override public void onAmbient() {
        if (followsApp()) refreshBackdrop();
    }

    void ambientChanged() {
        songOrApp(true);
    }

    /** Lower rows blur a song's poster behind them; an app's own picture is never blurred. */
    private float rowSoftness() { return followsApp() ? 0f : scroll; }

    /** Hands the screen over when a song starts or ends. */
    private void songOrApp(boolean force) {
        boolean show = media.title != null && !followsApp();
        runAmbient();
        // The recommendation's name stands above the song's row, also when a paused song appears, and never under the lyrics.
        pick.setTranslationY(Ui.p(media.title == null ? 628 : 490));
        if (show) caption("", "");
        if (show == songShown && !force) return;
        songShown = show;
        if (pages.isEmpty()) backdropView.setSoftness(rowSoftness());
        lyrics.setVisibility(show && lyricsOn() ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(noArt);
        // A new song's picture usually follows at once; hold what is there until then.
        if (show && media.art == null) handler.postDelayed(noArt, 2500); else refreshBackdrop();
    }

    private void caption(String from, String title) {
        boolean on = !title.isEmpty() && followsApp();
        if (on) {
            pickFrom.setText(from);
            pickTitle.setText(title);
        }
        for (View v : new View[]{pickFrom, pickTitle}) v.animate().alpha(on ? 1f : 0f).setDuration(on ? 500 : 180).start();
    }

    private void frost(Page p) {
        if (backdrop == null) return;
        List<GlassView> glass = p.controls != null ? p.controls.glass() : p.list != null ? p.list.glass() : Collections.emptyList();
        for (GlassView g : glass) g.setBackdrop(backdrop, pictures);
    }

    // ---- now playing ----

    @Override public void onSong() {
        boolean any = media.title != null;
        if (!any) {
            lyricsRequest++;
            shownSong = null;
            if (song.hasFocus()) focusTile(0);
            song.setVisibility(View.GONE);
            songOrApp(true);
            return;
        }
        String key = media.pkg + "|" + media.title + "|" + media.artist;
        song.setVisibility(View.VISIBLE);
        songTitle.setText(media.title);
        songArtist.setText(media.artist);
        onState();
        if (key.equals(shownSong)) return;
        shownSong = key;
        cover.setImageBitmap(media.art);
        // Hold the old poster briefly: the new artwork usually follows at once.
        handler.removeCallbacks(noArt);
        handler.postDelayed(noArt, 2500);
        findLyrics();
    }

    private String shownSong;
    private final Runnable noArt = () -> { if (media.art == null) refreshBackdrop(); };

    @Override public void onArt() {
        handler.removeCallbacks(noArt);
        cover.setImageBitmap(media.art);
        if (!followsApp()) refreshBackdrop();
    }

    @Override public void onState() {
        transport.get(1).setImageResource(media.playing ? R.drawable.ic_pause : R.drawable.ic_play);
        songOrApp(false);
        followLyrics.run();
    }

    void lyricsChanged() { if (media.title != null) findLyrics(); }
    void lyricSizeChanged() { lyrics.setTextSize(lyricSize()); }
    void clockChanged() { tick.run(); }

    private void findLyrics() {
        int id = ++lyricsRequest;
        lyrics.setVisibility(lyricsOn() && !followsApp() ? View.VISIBLE : View.GONE);
        if (!lyricsOn()) return;
        lyrics.setMessage("Mencari lirik…");
        String title = media.title, artist = media.artist;
        // The length often arrives a moment after the title, and it decides which version's timing fits.
        handler.postDelayed(() -> {
            if (id != lyricsRequest) return;
            long length = media.durationMs;
            network.execute(() -> {
                Lyrics.Result found = Lyrics.find(title, artist, length);
                handler.post(() -> {
                    if (id != lyricsRequest) return;
                    if (found == null) lyrics.setMessage("Lirik belum tersedia");
                    else lyrics.setLyrics(found);
                    followLyrics.run();
                });
            });
        }, 400);
    }

    /** Wakes exactly when the next line starts, and at least once a second for the progress bar. */
    private final Runnable followLyrics = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            if (!foreground || media.title == null) return;
            long at = media.position();
            ViewGroup.LayoutParams lp = progress.getLayoutParams();
            int width = media.durationMs > 0 ? Ui.p(6 + 614f * at / media.durationMs) : 0;
            if (lp.width != width) {
                lp.width = width;
                progress.setLayoutParams(lp);
            }
            long next = lyrics.follow(at, media.durationMs);
            if (media.playing) handler.postDelayed(this, next > 0 ? Math.max(30, Math.min(1000, next)) : 1000);
        }
    };

    // ---- tiles ----

    private void loadApps() {
        if (appsLoading) { appsStale = true; return; }
        appsLoading = true;
        pictures.execute(() -> {
            List<AppStore.App> found = store.load();
            handler.post(() -> {
                appsLoading = false;
                if (isDestroyed()) return;
                if (moving < 0) showApps(found);
                if (appsStale) { appsStale = false; loadApps(); }
            });
        });
    }

    private void showApps(List<AppStore.App> found) {
        StringBuilder key = new StringBuilder();
        for (AppStore.App a : found) key.append(a.key).append(System.identityHashCode(a.key.startsWith("input:") || a.key.equals(AppStore.SETTINGS) ? a.key.intern() : a)).append('|');
        if (key.toString().equals(appsKey)) return;
        boolean first = apps.isEmpty();
        appsKey = key.toString();
        int focused = focusedTile();
        String focusedKey = focused >= 0 ? apps.get(focused).key : null;
        apps = new ArrayList<>(found);
        ambient.expect(apps);
        while (tiles.size() < apps.size()) {
            TileView t = new TileView(this);
            t.setOnClickListener(v -> openTile(tiles.indexOf(v)));
            t.setOnLongClickListener(v -> { tileMenu(tiles.indexOf(v)); return true; });
            t.setOnFocusChangeListener((v, on) -> { if (on) tileFocused(tiles.indexOf(v)); else tileLabel.setText(""); });
            tiles.add(t);
            tileLayer.addView(t, new FrameLayout.LayoutParams(Ui.p(TILE_W), Ui.p(TILE_H)));
        }
        while (tiles.size() > apps.size()) tileLayer.removeView(tiles.remove(tiles.size() - 1));
        for (int i = 0; i < tiles.size(); i++) tiles.get(i).bind(apps.get(i));
        place(dockY, scroll);
        if (!pages.isEmpty()) return;
        // Stay on the same app, or on its neighbour if it was just hidden or removed.
        int back = Math.max(0, focused);
        for (int i = 0; i < apps.size(); i++) if (apps.get(i).key.equals(focusedKey)) back = i;
        // Android first focuses the clock, the only thing there until the apps have loaded.
        if (focused >= 0 || first || root.findFocus() == null) focusTile(back);
    }

    private int focusedTile() {
        View f = getCurrentFocus();
        return f instanceof TileView ? tiles.indexOf(f) : -1;
    }

    private void focusTile(int i) {
        if (!tiles.isEmpty()) tiles.get(Math.max(0, Math.min(tiles.size() - 1, i))).requestFocus();
    }

    private void tileFocused(int i) {
        int row = i / COLS;
        // Focus in the dock is the home screen; anything lower brings the grid up and the backdrop out of focus.
        scrollTo(row == 0 && moving < 0 ? 0 : 1, row == 0 && moving < 0 ? DOCK_HOME : Math.min(DOCK_APPS, 835 - ROW * row));
        label(i);
        if (moving < 0) ambient.highlight(apps.get(i));
        // The previous app's title goes at once; its picture stays until the next one is ready.
        if (ambient.waiting && followsApp()) refreshBackdrop();
    }

    private void label(int i) {
        tileLabel.setText(i >= COLS && i < apps.size() ? apps.get(i).label : "");
        tileLabel.setTranslationX(Ui.p(LEFT + (i % COLS) * STEP + TILE_W / 2 - (STEP + 60) / 2));
        tileLabel.setTranslationY(Ui.p(40 + (i / COLS) * ROW + TILE_H + 24));
        tileLabel.bringToFront();
    }

    private void scrollTo(float target, float y) {
        if (scroller != null) scroller.cancel();
        float from = scroll, fromY = dockY;
        if (from == target && fromY == y) return;
        scroller = ValueAnimator.ofFloat(0f, 1f).setDuration(340);
        scroller.setInterpolator(Ui.EASE);
        scroller.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            place(fromY + (y - fromY) * t, from + (target - from) * t);
        });
        scroller.start();
    }

    /** Put every tile where it belongs for this scroll position. */
    private void place(float y, float amount) {
        dockY = y;
        scroll = amount;
        tileLayer.setTranslationY(y * Ui.scale);
        dockGlass.setPlain(amount);
        backdropView.setSoftness(rowSoftness());
        float away = (DOCK_HOME - y) * 0.55f * Ui.scale;
        song.setAlpha(Math.max(0f, 1f - amount * 1.8f));
        song.setTranslationY(-away);
        pick.setAlpha(song.getAlpha());
        placeMark(y, amount);
        clockPill.setAlpha(Math.max(0f, 1f - amount * 1.8f));
        // On the home screen the first grid row waits closer to the dock, just peeking in.
        float tuck = 31 * (1 - amount);
        for (int i = 0; i < tiles.size(); i++) {
            TileView t = tiles.get(i);
            t.setTranslationX((LEFT + (i % COLS) * STEP) * Ui.scale);
            t.setTranslationY((40 + (i / COLS) * ROW - (i >= COLS ? tuck : 0)) * Ui.scale);
        }
    }

    private void openTile(int i) {
        if (i < 0 || moving >= 0) return;
        AppStore.App a = apps.get(i);
        if (a.key.equals(AppStore.SETTINGS)) { settings(); return; }
        Intent intent = store.intent(a.key);
        if (intent == null) { toast("Aplikasi ini sudah tidak ada"); loadApps(); return; }
        View t = tiles.get(i);
        start(intent, ActivityOptions.makeScaleUpAnimation(t, 0, 0, t.getWidth(), t.getHeight()).toBundle());
    }

    private void tileMenu(int i) {
        if (i < 0 || moving >= 0) return;
        AppStore.App a = apps.get(i);
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("Pindahkan", () -> { back(); beginMove(tiles.get(i)); }));
        boolean app = !a.key.contains(":");
        if (!a.key.equals(AppStore.SETTINGS)) rows.add(new Row("Sembunyikan", () -> {
            back();
            store.setHidden(a.key, true);
            loadApps();
            toast(a.label + " disembunyikan. Tampilkan lagi dari Kontrol cepat.");
        }));
        if (app) rows.add(new Row("Info aplikasi", () -> { back(); start(appInfo(a.key), null); }));
        menu(a.label, rows);
    }

    static Intent appInfo(String pkg) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
    }

    // ---- moving a tile ----

    private void beginMove(TileView t) {
        beforeMove = new ArrayList<>(apps);
        moving = tiles.indexOf(t);
        t.requestFocus();
        t.setMoving(true);
        tileFocused(moving);
        toast("Geser dengan tombol arah, OK untuk menyimpan, Back untuk batal");
    }

    private void moveBy(int dx, int dy) {
        int to = moving + dx + dy * COLS;
        if (dx < 0 && moving % COLS == 0 || dx > 0 && moving % COLS == COLS - 1 || to < 0) return;
        if (to >= tiles.size()) {
            if (dy <= 0 || moving / COLS == (tiles.size() - 1) / COLS) return;
            to = tiles.size() - 1;
        }
        tiles.add(to, tiles.remove(moving));
        apps.add(to, apps.remove(moving));
        moving = to;
        for (int i = 0; i < tiles.size(); i++) {
            tiles.get(i).animate().translationX((LEFT + (i % COLS) * STEP) * Ui.scale)
                    .translationY((40 + (i / COLS) * ROW) * Ui.scale).setInterpolator(Ui.EASE).setDuration(200).start();
        }
        tileFocused(moving);
    }

    /** Only OK saves; Back, or leaving the screen, puts everything back. */
    private void endMove(boolean save) {
        TileView t = tiles.get(moving);
        String key = t.app.key;
        moving = -1;
        t.setMoving(false);
        if (save) {
            List<String> order = new ArrayList<>();
            for (AppStore.App a : apps) order.add(a.key);
            store.saveOrder(order);
            toast("Urutan tersimpan");
        } else {
            apps = beforeMove;
            for (int i = 0; i < tiles.size(); i++) tiles.get(i).bind(apps.get(i));
        }
        beforeMove = null;
        appsKey = "";
        for (TileView v : tiles) v.animate().cancel();
        for (TileView v : tiles) { v.setRotation(0); v.setScaleX(1); v.setScaleY(1); v.setTranslationZ(0); }
        place(dockY, scroll);
        for (int i = 0; i < apps.size(); i++) {
            if (!apps.get(i).key.equals(key)) continue;
            tiles.get(i).clearFocus();
            focusTile(i);
            tileFocused(i);
        }
        runAmbient();
        loadApps();
    }

    // ---- pages over home ----

    private Page open(View v, ListPanel list, ControlCenter controls, boolean dims) {
        Page p = new Page();
        p.view = v;
        p.list = list;
        p.controls = controls;
        p.dims = dims;
        p.returnTo = getCurrentFocus();
        if (!pages.isEmpty()) hide(pages.getLast().view);
        pages.addLast(p);
        overlay.addView(v, Ui.fill());
        frost(p);
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(200).start();
        cover(dims);
        runAmbient();
        return p;
    }

    private void hide(View v) {
        v.animate().cancel();
        v.setVisibility(View.INVISIBLE);
    }

    /** Full pages push the home screen out of focus; quick controls leave it as it is. */
    private void cover(boolean dims) {
        home.animate().alpha(dims ? 0f : 1f).setDuration(220).start();
        backdropView.setSoftness(dims ? 1f : rowSoftness());
        // Quick controls and their sheets use the corner where the clock and the music buttons sit.
        boolean corner = !pages.isEmpty() && pages.getFirst().controls != null;
        clockPill.setVisibility(corner ? View.INVISIBLE : View.VISIBLE);
        for (View b : transport) b.setVisibility(corner ? View.INVISIBLE : View.VISIBLE);
    }

    void back() {
        if (moving >= 0) { endMove(false); return; }
        if (!pages.isEmpty() && pages.getLast().controls != null && pages.getLast().controls.back()) return;
        if (pages.isEmpty()) {
            if (focusedTile() != 0) focusTile(0);
            return;
        }
        Page p = pages.removeLast();
        overlay.removeView(p.view);
        if (!pages.isEmpty()) {
            Page under = pages.getLast();
            under.view.setVisibility(View.VISIBLE);
            under.view.setAlpha(1f);
            if (under.controls != null) under.controls.refresh();
            if (under.list != null) under.list.refresh();
        }
        if (p.controls != null) watching(false);
        cover(!pages.isEmpty() && pages.getLast().dims);
        runAmbient();
        if (p.returnTo != null && p.returnTo.isAttachedToWindow()) p.returnTo.requestFocus();
        else focusTile(0);
    }

    private void closePages() {
        while (!pages.isEmpty()) back();
    }

    /** Android takes a moment to apply a change made from a list. */
    void refreshPagesSoon() { handler.postDelayed(this::refreshPages, 250); }

    void refreshPages() {
        for (Page p : pages) {
            if (p.controls != null) p.controls.refresh();
            if (p.list != null) p.list.refresh();
        }
    }

    private void openControls() {
        if (cameras == null) cameras = new CctvPanel(this, this::frost);
        ControlCenter c = new ControlCenter(this, this, cameras);
        c.setClock(clockText.getText().toString());
        c.refresh();
        open(c, null, c, false);
        c.focusFirst();
    }

    void sheetPage(String title, List<Row> rows) {
        FrameLayout f = Ui.layer(this);
        TextView t = Ui.text(this, title, 38, 0xFFFFFFFF, 700);
        t.setShadowLayer(Ui.p(8), 0, Ui.p(1), 0x80000000);
        Ui.put(f, t, 1370, 46, 498, 58);
        ListPanel list = new ListPanel(this, ListPanel.SHEET, rows);
        f.addView(list, Ui.fill());
        open(f, list, null, false);
        list.focus(0);
    }

    private void menu(String title, List<Row> rows) {
        FrameLayout f = Ui.layer(this);
        f.setBackgroundColor(0x99080A10);
        int shown = Math.min(8, Math.max(1, rows.size()));
        float w = 620, h = 130 + shown * 84, x = (1920 - w) / 2, y = (1080 - h) / 2;
        View card = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(Ui.p(40));
        d.setColor(0xF0282C38);
        d.setStroke(Math.max(1, Ui.p(1.5f)), 0x38FFFFFF);
        card.setBackground(d);
        Ui.put(f, card, x, y, w, h);
        Ui.put(f, Ui.text(this, title, 32, 0xF5FFFFFF, 700), x + 38, y + 24, w - 76, 60);
        ListPanel list = new ListPanel(this, new ListPanel.Style(x + 22, y + 102, w - 44, 74, 84, 28, 24, 0x14FFFFFF, 8, false), rows);
        f.addView(list, Ui.fill());
        open(f, list, null, false);
        list.focus(0);
    }

    void settingsPage(String title, List<Row> rows) {
        FrameLayout f = Ui.layer(this);
        TextView t = Ui.text(this, title, 54, 0xD9FFFFFF, 700);
        t.setGravity(Gravity.CENTER);
        Ui.put(f, t, 460, 60, 1000, 76);
        ImageView card = new ImageView(this);
        card.setImageResource(R.drawable.icon_mark);
        GradientDrawable d = new GradientDrawable();
        d.setColor(0xFF4A2C1F);
        d.setCornerRadius(Ui.p(125));
        card.setBackground(d);
        Ui.put(f, card, 283, 252, 546, 546);
        ListPanel list = new ListPanel(this, ListPanel.SETTINGS, rows);
        f.addView(list, Ui.fill());
        open(f, list, null, true);
        list.focus(0);
    }

    // ---- asked for by the phone remote, also while another app is in front; main thread ----

    static volatile HomeActivity live;
    private static String wish;
    private static long wishUntil;

    static void ask(String what) {
        HomeActivity home = live;
        if (home != null && home.foreground) { home.grant(what); return; }
        // What is chosen on the home screen makes no sense in another app.
        if (what.equals("menu")) return;
        wish = what;
        wishUntil = SystemClock.elapsedRealtime() + 6000;
        HomeKeyService.goHome();
    }

    private void grantWish() {
        String what = wish;
        wish = null;
        if (what != null && SystemClock.elapsedRealtime() < wishUntil) handler.postDelayed(() -> { if (foreground) grant(what); }, 300);
    }

    private void grant(String what) {
        if (intro != null) intro.skip();
        if (what.equals("menu")) {
            if (pages.isEmpty() && moving < 0) tileMenu(focusedTile());
            return;
        }
        home();
        switch (what) {
            case "settings": settings(); break;
            case "search": search(); break;
            case "controls": openControls(); break;
            case "cctv": openControls(); pages.getLast().controls.openCctv(); break;
            case "inputs": openControls(); sheet("inputs"); break;
            case "audio": openControls(); sheet("audio"); break;
            default: // a newer page than this TV knows
        }
    }

    // ---- cameras ----

    private CctvPanel cameras;

    /** Before the account is signed out: nothing of it stays open. */
    void forgetCameras() {
        if (cameras != null) cameras.release();
        cameras = null;
    }

    @Override public void watching(boolean on) {
        song.animate().alpha(on ? 0f : 1f).setDuration(200).start();
        pick.animate().alpha(on ? 0f : 1f).setDuration(200).start();
    }

    @Override public void frost() {
        for (Page p : pages) frost(p);
    }

    // ---- quick controls ----

    @Override public void home() {
        if (moving >= 0) endMove(false);
        closePages();
        focusTile(0);
    }

    @Override public void power() {
        if (HomeKeyService.sleepNow()) home(); else needService();
    }

    void needService() {
        toast("Aktifkan \"Tombol Home\" NanOS di Aksesibilitas agar TV bisa dimatikan dari sini");
    }

    @Override public void wifi() { start(Settings.ACTION_WIFI_SETTINGS); }
    @Override public void accessibility() { start(Settings.ACTION_ACCESSIBILITY_SETTINGS); }
    @Override public void remotes() { start(Settings.ACTION_BLUETOOTH_SETTINGS); }

    @Override public void search() {
        for (String action : new String[]{"android.search.action.GLOBAL_SEARCH", Intent.ACTION_ASSIST}) {
            Intent i = new Intent(action);
            if (i.resolveActivity(getPackageManager()) != null) {
                start(i, null);
                return;
            }
        }
        toast("Pencarian tidak tersedia di TV ini");
    }

    @Override public void hiddenApps() {
        List<Row> rows = new ArrayList<>();
        for (String key : store.hidden()) {
            rows.add(new Row(store.name(key), () -> {
                store.setHidden(key, false);
                loadApps();
                back();
            }).value(() -> "Tampilkan"));
        }
        if (rows.isEmpty()) rows.add(new Row("Tidak ada", this::back));
        menu("Aplikasi tersembunyi", rows);
    }

    @Override public String network() { return online ? ssid : "Terputus"; }
    @Override public boolean online() { return online; }

    // What these show is in SettingsPages; quick controls only ask for them here.
    @Override public void settings() { settings.open(); }
    @Override public void sheet(String name) { settings.sheet(name); }
    @Override public boolean quiet() { return settings.quiet(); }
    @Override public String sleepLabel() { return settings.sleepLabel(); }

    // ---- keys ----

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (intro != null && e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP && e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN && e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_MUTE) {
            // Any key goes straight to the home screen.
            if (down && e.getRepeatCount() == 0) intro.skip();
            return true;
        }
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (down) direction(-1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (down) direction(1, 0); return true;
            case KeyEvent.KEYCODE_DPAD_UP: if (down) direction(0, -1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (down) direction(0, 1); return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                // On release, so the same press never also reaches the screen underneath.
                if (!down && !e.isCanceled()) back();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (down && e.getRepeatCount() == 0 && pages.isEmpty()) tileMenu(focusedTile());
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (down && e.getRepeatCount() == 0 && media.title != null) { media.toggle(); return true; }
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down && e.getRepeatCount() > 0) return true;
                if (moving >= 0) {
                    if (down) endMove(true);
                    return true;
                }
                break;
            default:
        }
        return super.dispatchKeyEvent(e);
    }

    private void direction(int dx, int dy) {
        if (moving >= 0) { moveBy(dx, dy); return; }
        if (!pages.isEmpty()) {
            Page p = pages.getLast();
            if (p.controls != null) p.controls.move(dx, dy);
            else p.list.move(dx, dy);
            return;
        }
        View f = getCurrentFocus();
        int tile = focusedTile();
        boolean playing = song.getVisibility() == View.VISIBLE;
        if (f == clockPill) {
            if (dy > 0 || dx < 0) { if (playing) transport.get(1).requestFocus(); else focusTile(COLS - 1); }
            else if (dy < 0) openControls();
        } else if (transport.contains(f)) {
            int i = transport.indexOf(f);
            if (dy < 0) clockPill.requestFocus();
            else if (dy > 0) focusTile(COLS - 1);
            else if (i + dx >= 0 && i + dx < 3) transport.get(i + dx).requestFocus();
        } else if (tile >= 0) {
            int next = tile + dx + dy * COLS;
            if (dx != 0 && next / COLS != tile / COLS || dx < 0 && tile == 0) return;
            if (next < 0) {
                if (playing) transport.get(1).requestFocus(); else clockPill.requestFocus();
            } else if (next < tiles.size()) {
                focusTile(next);
            } else if (dy > 0 && tile / COLS < (tiles.size() - 1) / COLS) {
                focusTile(tiles.size() - 1);
            }
        } else {
            focusTile(0);
        }
    }

    // ---- helpers ----

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            String now = new SimpleDateFormat(prefs.getBoolean("nanos_24h", true) ? "HH:mm" : "h:mm", Locale.US).format(new Date());
            clockText.setText(now);
            for (Page p : pages) if (p.controls != null) p.controls.setClock(now);
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 20);
        }
    };

    void start(String action) {
        start(new Intent(action), null);
    }

    void start(Intent intent, Bundle options) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options);
        } catch (RuntimeException missing) {
            // Many TVs leave out some of Android's settings screens; the main one always exists.
            if (intent.getAction() != null && intent.getAction().startsWith("android.settings.") && !Settings.ACTION_SETTINGS.equals(intent.getAction())) {
                toast("Halaman ini tidak ada di TV ini, membuka Pengaturan Android");
                start(Settings.ACTION_SETTINGS);
            } else {
                toast("Tidak bisa dibuka");
            }
        }
    }

    void askForRecommendations() {
        requestPermissions(new String[]{Ambient.LISTINGS}, 1);
    }

    void askForBluetooth() {
        requestPermissions(PhoneRemote.PERMISSIONS, 2);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == 2) HomeKeyService.phoneRemoteChanged();
        refreshPages();
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
