package com.rampey.materialtv;

import android.app.NotificationManager;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.tv.TvInputInfo;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * What the settings pages and the quick controls' sheets list, and what each line does. HomeActivity draws the pages
 * and keeps track of which one is open.
 */
final class SettingsPages {
    private static final int[] SLEEP = {0, 15, 30, 45, 60, 90, 120};

    private final HomeActivity home;
    private final SharedPreferences prefs;
    private final AppStore store;
    private final Media media;

    SettingsPages(HomeActivity home, SharedPreferences prefs, AppStore store, Media media) {
        this.home = home;
        this.prefs = prefs;
        this.store = store;
        this.media = media;
    }

    void open() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Umum", this::generalPage).opens());
        r.add(new Row("Akun", () -> home.start(Settings.ACTION_SYNC_SETTINGS)).opens());
        r.add(new Row("Video dan audio", this::videoPage).opens());
        r.add(new Row("Lirik", this::lyricsPage).opens());
        r.add(new Row("Latar belakang", this::wallpaperPage).opens());
        r.add(new Row("CCTV", this::cctvPage).opens());
        r.add(new Row("Screensaver dan tidur", this::sleepPage).opens());
        r.add(new Row("Notifikasi", () -> home.settingsPage("Jangan ganggu", quietRows())).opens());
        r.add(new Row("Remote dan perangkat", this::remotePage).opens());
        r.add(new Row("Aksesibilitas", home::accessibility).opens());
        r.add(new Row("Aplikasi", this::appsPage).opens());
        r.add(new Row("Jaringan", home::wifi).value(home::network).opens());
        r.add(new Row("Pengaturan Android", () -> home.start(Settings.ACTION_SETTINGS)).opens());
        home.settingsPage("Pengaturan", r);
    }

    private void generalPage() {
        List<Row> r = new ArrayList<>();
        r.add(flag("Format 24 jam", "nanos_24h", true, home::clockChanged));
        r.add(flag("Intro saat TV menyala", "nanos_intro", true, home::refreshPages));
        if (prefs.getBoolean("nanos_intro", true)) {
            r.add(flag("Suara intro", "nanos_intro_sound", true, () -> { }));
            r.add(new Row("Putar intro", home::showIntro));
        }
        r.add(new Row("Tombol Home dan daya", home::accessibility).value(() -> HomeKeyService.running() ? "Aktif" : "Belum diizinkan"));
        r.add(new Row("Akses lagu yang diputar", () -> home.start(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                .value(() -> media.allowed() ? "Aktif" : "Belum diizinkan"));
        r.add(new Row("Versi NanOS", () -> home.start(HomeActivity.appInfo(home.getPackageName()), null)).value(this::version));
        home.settingsPage("Umum", r);
    }

    private String version() {
        try {
            return home.getPackageManager().getPackageInfo(home.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException impossible) {
            return "";
        }
    }

    private void videoPage() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Layar", () -> home.start(Settings.ACTION_DISPLAY_SETTINGS)).opens());
        r.add(new Row("Suara", () -> home.start(Settings.ACTION_SOUND_SETTINGS)).opens());
        home.settingsPage("Video dan audio", r);
    }

    private void lyricsPage() {
        List<Row> r = new ArrayList<>();
        r.add(flag("Lirik live", "nanos_lyrics", true, home::lyricsChanged));
        r.add(choice("Ukuran lirik", "nanos_lyric_size", 1, new String[]{"Kecil", "Sedang", "Besar"}, home::lyricSizeChanged));
        home.settingsPage("Lirik", r);
    }

    private void wallpaperPage() {
        List<Row> r = new ArrayList<>();
        r.add(flag("Poster lagu", "nanos_poster", true, home::refreshBackdrop));
        r.add(flag("Ikuti aplikasi saat tidak ada lagu", "nanos_follow_app", true, home::ambientChanged));
        Row picks = flag("Rekomendasi aplikasi", "nanos_recommend", true, home::ambientChanged);
        Runnable toggle = picks.action;
        picks.action = () -> { if (Ambient.allowed(home)) toggle.run(); else home.askForRecommendations(); };
        picks.value(() -> !Ambient.allowed(home) ? "Belum diizinkan" : prefs.getBoolean("nanos_recommend", true) ? "Aktif" : "Mati");
        r.add(picks);
        r.add(choice("Ketajaman poster", "nanos_sharpness", 0, new String[]{"Tajam", "Lembut", "Buram"}, home::refreshBackdrop));
        Row dark = new Row("Gelapkan poster");
        dark.value(() -> "‹  " + home.dim() + "%  ›");
        dark.adjust(d -> {
            prefs.edit().putInt("nanos_dim", Math.max(0, Math.min(60, home.dim() + d * 10))).apply();
            home.refreshBackdrop();
        });
        dark.action = () -> dark.adjust.accept(home.dim() >= 60 ? -6 : 1);
        r.add(dark);
        home.settingsPage("Latar belakang", r);
    }

    private void remotePage() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Perangkat Bluetooth", home::remotes).opens());
        Row phone = new Row("Remote iPhone", () -> {
            if (!HomeKeyService.running()) { home.needService(); return; }
            boolean on = !PhoneRemote.wanted(home) || !PhoneRemote.allowed(home);
            PhoneRemote.want(home, on);
            if (on && !PhoneRemote.allowed(home)) home.askForBluetooth();
            HomeKeyService.phoneRemoteChanged();
            home.refreshPagesSoon();
        });
        r.add(phone.value(() -> !PhoneRemote.wanted(home) ? "Mati" : HomeKeyService.running() ? PhoneRemote.state() : "Belum diizinkan"));
        r.add(new Row("Kode sambung", home::refreshPagesSoon).value(() -> PhoneRemote.wanted(home) ? PhoneRemote.code() : ""));
        r.add(new Row("Lupakan semua iPhone", () -> {
            if (!HomeKeyService.running()) { home.needService(); return; }
            HomeKeyService.forgetPhones();
            home.toast("Semua iPhone perlu kode lagi");
            home.refreshPagesSoon();
        }).value(() -> String.valueOf(PhoneRemote.phones(home))));
        home.settingsPage("Remote dan perangkat", r);
    }

    private void cctvPage() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Keluar dari akun Bardi", () -> {
            try {
                home.forgetCameras();
                CctvPanel.signOut(home, () -> home.toast("Akun Bardi dikeluarkan dari TV ini"));
            } catch (RuntimeException e) {
                home.toast("Android System WebView tidak ada di TV ini");
            }
        }));
        home.settingsPage("CCTV", r);
    }

    private void sleepPage() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Screensaver", () -> home.start(Settings.ACTION_DREAM_SETTINGS)).opens());
        r.add(new Row("Timer tidur", () -> home.settingsPage("Timer tidur", sleepRows())).value(this::sleepLabel).opens());
        home.settingsPage("Screensaver dan tidur", r);
    }

    private void appsPage() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Aplikasi tersembunyi", home::hiddenApps).value(() -> String.valueOf(store.hidden().size())).opens());
        r.add(new Row("Kelola aplikasi", () -> home.start(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)).opens());
        home.settingsPage("Aplikasi", r);
    }

    private Row flag(String label, String key, boolean normal, Runnable then) {
        Row r = new Row(label, () -> {
            prefs.edit().putBoolean(key, !prefs.getBoolean(key, normal)).apply();
            then.run();
        });
        r.value(() -> prefs.getBoolean(key, normal) ? "Aktif" : "Mati");
        r.adjust(d -> r.action.run());
        return r;
    }

    private Row choice(String label, String key, int normal, String[] names, Runnable then) {
        Row r = new Row(label);
        r.value(() -> "‹  " + names[prefs.getInt(key, normal)] + "  ›");
        r.adjust(d -> {
            prefs.edit().putInt(key, Math.floorMod(prefs.getInt(key, normal) + d, names.length)).apply();
            then.run();
        });
        r.action = () -> r.adjust.accept(1);
        return r;
    }

    // ---- shared with quick controls ----

    void sheet(String name) {
        switch (name) {
            case "dnd": home.sheetPage("Jangan ganggu", quietRows()); break;
            case "audio": home.sheetPage("Audio", audioRows()); break;
            case "sleep": home.sheetPage("Timer tidur", sleepRows()); break;
            default: home.sheetPage("Input", inputRows());
        }
    }

    private List<Row> quietRows() {
        List<Row> r = new ArrayList<>();
        r.add(new Row("Jangan ganggu", () -> setQuiet(quiet() ? NotificationManager.INTERRUPTION_FILTER_ALL : NotificationManager.INTERRUPTION_FILTER_NONE))
                .value(() -> quiet() ? "Aktif" : "Mati"));
        r.add(new Row("Hanya prioritas", () -> setQuiet(NotificationManager.INTERRUPTION_FILTER_PRIORITY))
                .value(() -> home.getSystemService(NotificationManager.class).getCurrentInterruptionFilter()
                        == NotificationManager.INTERRUPTION_FILTER_PRIORITY ? "✓" : ""));
        return r;
    }

    private void setQuiet(int filter) {
        NotificationManager m = home.getSystemService(NotificationManager.class);
        if (!m.isNotificationPolicyAccessGranted()) {
            home.toast("Izinkan akses lagu yang diputar untuk NanOS di Pengaturan → Umum dulu");
            return;
        }
        m.setInterruptionFilter(filter);
        home.refreshPagesSoon();
    }

    private List<Row> audioRows() {
        AudioManager a = home.getSystemService(AudioManager.class);
        List<Row> r = new ArrayList<>();
        Row volume = new Row("Volume");
        volume.value(() -> a.isVolumeFixed() ? "Diatur perangkat audio"
                : "‹  " + Math.round(100f * a.getStreamVolume(AudioManager.STREAM_MUSIC) / a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) + "%  ›");
        volume.adjust(d -> a.adjustStreamVolume(AudioManager.STREAM_MUSIC, d > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0));
        r.add(volume);
        r.add(new Row("Bisukan", () -> a.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0))
                .value(() -> a.isStreamMute(AudioManager.STREAM_MUSIC) ? "Aktif" : "Mati"));
        r.add(new Row("Pengaturan suara", () -> home.start(Settings.ACTION_SOUND_SETTINGS)).opens());
        return r;
    }

    private List<Row> sleepRows() {
        List<Row> r = new ArrayList<>();
        for (int minutes : SLEEP) {
            r.add(new Row(minutes == 0 ? "Mati" : minutes + " menit", () -> {
                if (!HomeKeyService.sleepIn(minutes)) { home.needService(); return; }
                home.toast(minutes == 0 ? "Timer tidur dimatikan" : "TV tidur dalam " + minutes + " menit");
                home.back();
            }).value(() -> HomeKeyService.sleepChoice() == minutes ? "✓" : ""));
        }
        return r;
    }

    private List<Row> inputRows() {
        List<Row> r = new ArrayList<>();
        for (TvInputInfo in : AppStore.sockets(home)) r.add(new Row(store.label(in), () -> home.start(AppStore.passthrough(in.getId()), null)));
        if (r.isEmpty()) r.add(new Row("Tidak ada input", home::back));
        return r;
    }

    boolean quiet() {
        int f = home.getSystemService(NotificationManager.class).getCurrentInterruptionFilter();
        return f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
    }

    String sleepLabel() {
        int left = HomeKeyService.sleepMinutesLeft();
        return left > 0 ? left + " menit" : "";
    }
}
