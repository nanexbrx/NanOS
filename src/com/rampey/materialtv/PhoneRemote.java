package com.rampey.materialtv;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An iPhone as a Bluetooth remote. iOS lets no app pose as a Bluetooth keyboard, so the TV offers a small Bluetooth
 * service of its own and the remote page on the phone writes key numbers to it. HomeKeyService presses the keys, and
 * also keeps this running while other apps are on screen.
 * A phone is let in once with the six digits shown in Pengaturan; after that it uses the key it was given.
 */
final class PhoneRemote {
    static final UUID SERVICE = UUID.fromString("6e616e6f-7300-4b1d-9c52-0a5e7d3f1c00");
    private static final UUID KEYS = UUID.fromString("6e616e6f-7301-4b1d-9c52-0a5e7d3f1c00");
    private static final UUID ENTRY = UUID.fromString("6e616e6f-7302-4b1d-9c52-0a5e7d3f1c00");
    static final String[] PERMISSIONS = {Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE};
    private static final int MOST_PHONES = 8;
    private static final int TRIES = 5;
    private static final long REST_MS = 60_000;

    private static final SecureRandom random = new SecureRandom();
    private static volatile String code = freshCode();
    private static volatile String state = "";

    private final AccessibilityService keys;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final PowerManager power;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** What each connected phone reads back after trying to get in; "K…" means it is in. */
    private final Map<String, String> answers = new ConcurrentHashMap<>();
    /** What a phone that is in reads back after a command; see command(). */
    private final Map<String, byte[]> replies = new ConcurrentHashMap<>();
    private final Map<String, byte[]> pictures = new ConcurrentHashMap<>();
    private volatile byte[] list = new byte[0];
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private boolean listening;
    private int misses;
    private long restUntil;

    PhoneRemote(AccessibilityService keys) {
        this.keys = keys;
        prefs = prefs(keys);
        audio = keys.getSystemService(AudioManager.class);
        power = keys.getSystemService(PowerManager.class);
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("remote", Context.MODE_PRIVATE); }

    static boolean wanted(Context c) { return prefs(c).getBoolean("on", false); }

    static void want(Context c, boolean on) { prefs(c).edit().putBoolean("on", on).apply(); }

    static int phones(Context c) { return prefs(c).getStringSet("phones", Set.of()).size(); }

    static boolean allowed(Context c) {
        for (String p : PERMISSIONS) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    static String code() { return code.substring(0, 3) + " " + code.substring(3); }

    static String state() { return state; }

    private static String freshCode() { return String.format(Locale.US, "%06d", random.nextInt(1_000_000)); }

    // ---- on and off; main thread ----

    void refresh() {
        stop();
        if (!wanted(keys)) { say("Mati"); return; }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) { say("Butuh Android 13"); return; }
        if (!allowed(keys)) { say("Belum diizinkan"); return; }
        if (!listening) {
            keys.registerReceiver(bluetooth, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
            listening = true;
        }
        BluetoothManager m = keys.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = m == null ? null : m.getAdapter();
        if (a == null) { say("TV ini tanpa Bluetooth"); return; }
        if (!a.isEnabled()) { say("Bluetooth mati"); return; }
        advertiser = a.getBluetoothLeAdvertiser();
        if (advertiser == null) { say("Tidak didukung TV ini"); return; }
        try {
            server = m.openGattServer(keys, phone);
            if (server == null) { say("Bluetooth belum siap"); main.postDelayed(again, 5000); return; }
            BluetoothGattService s = new BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            s.addCharacteristic(new BluetoothGattCharacteristic(KEYS,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE));
            s.addCharacteristic(new BluetoothGattCharacteristic(ENTRY,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_WRITE | BluetoothGattCharacteristic.PERMISSION_READ));
            say("Menyiapkan…");
            server.addService(s); // advertising starts once the service is in place
        } catch (RuntimeException e) { // permission taken back, or Bluetooth going down
            Log.w("NanOS", "phone remote", e);
            stop();
            say("Bluetooth bermasalah");
        }
    }

    void close() {
        stop();
        if (listening) keys.unregisterReceiver(bluetooth);
        listening = false;
    }

    /** Every phone needs the code again. */
    void forgetPhones() {
        prefs.edit().remove("phones").apply();
        refresh(); // also drops the phones connected now
    }

    private void stop() {
        main.removeCallbacks(again);
        try {
            if (advertiser != null) advertiser.stopAdvertising(shown);
        } catch (RuntimeException ignored) { // Bluetooth is already off
        }
        try {
            if (server != null) server.close();
        } catch (RuntimeException ignored) {
        }
        advertiser = null;
        server = null;
        answers.clear();
        replies.clear();
    }

    private final Runnable again = this::refresh;

    private static void say(String s) {
        state = s;
        Log.i("NanOS", "phone remote: " + s);
    }

    private final BroadcastReceiver bluetooth = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int now = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0);
            if (now == BluetoothAdapter.STATE_ON || now == BluetoothAdapter.STATE_OFF) refresh();
        }
    };

    private void advertise() {
        if (advertiser == null) return;
        AdvertiseSettings how = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true).setTimeout(0).build();
        AdvertiseData what = new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).build();
        try {
            advertiser.startAdvertising(how, what, shown);
        } catch (RuntimeException e) {
            Log.w("NanOS", "phone remote", e);
            say("Bluetooth bermasalah");
        }
    }

    private final AdvertiseCallback shown = new AdvertiseCallback() {
        @Override public void onStartSuccess(AdvertiseSettings s) { say("Siap"); }
        @Override public void onStartFailure(int error) {
            say(error == ADVERTISE_FAILED_FEATURE_UNSUPPORTED ? "Tidak didukung TV ini" : "Gagal (" + error + ")");
        }
    };

    // ---- what the phone sends; Bluetooth's own threads, so a busy home screen does not hold keys up ----

    private final BluetoothGattServerCallback phone = new BluetoothGattServerCallback() {
        @Override public void onServiceAdded(int status, BluetoothGattService s) {
            main.post(status == BluetoothGatt.GATT_SUCCESS ? PhoneRemote.this::advertise : () -> say("Gagal (" + status + ")"));
        }

        @Override public void onConnectionStateChange(BluetoothDevice d, int status, int now) {
            if (now == BluetoothProfile.STATE_CONNECTED) return;
            answers.remove(d.getAddress());
            replies.remove(d.getAddress());
        }

        @Override public void onCharacteristicWriteRequest(BluetoothDevice d, int id, BluetoothGattCharacteristic c,
                boolean prepared, boolean reply, int offset, byte[] value) {
            boolean good = !prepared && offset == 0 && value != null && value.length > 0;
            if (good && KEYS.equals(c.getUuid())) {
                good = answers.getOrDefault(d.getAddress(), "").startsWith("K");
                if (good) press(value[0]);
            } else if (good && ENTRY.equals(c.getUuid())) {
                String said = new String(value, StandardCharsets.UTF_8), who = d.getAddress();
                if (said.charAt(0) != 'C' && said.charAt(0) != 'T' && answers.getOrDefault(who, "").startsWith("K")) {
                    replies.put(who, command(said));
                } else {
                    replies.remove(who);
                    answers.put(who, enter(said));
                }
            }
            if (reply) respond(d, id, good ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_WRITE_NOT_PERMITTED, 0, null);
        }

        @Override public void onCharacteristicReadRequest(BluetoothDevice d, int id, int offset, BluetoothGattCharacteristic c) {
            byte[] reply = replies.get(d.getAddress());
            byte[] all = reply != null ? reply : answers.getOrDefault(d.getAddress(), "").getBytes(StandardCharsets.US_ASCII);
            byte[] rest = offset >= all.length ? new byte[0] : java.util.Arrays.copyOfRange(all, offset, all.length);
            respond(d, id, BluetoothGatt.GATT_SUCCESS, offset, rest);
        }
    };

    private void respond(BluetoothDevice d, int id, int status, int offset, byte[] value) {
        BluetoothGattServer s = server;
        try {
            if (s != null) s.sendResponse(d, id, status, offset, value);
        } catch (RuntimeException ignored) { // the phone is gone
        }
    }

    /** "C" + code or "T" + key in; "K" + key, "N" (no) or "W" (too many tries, wait a minute) out. */
    private synchronized String enter(String said) {
        String rest = said.substring(1);
        Set<String> known = new HashSet<>(prefs.getStringSet("phones", Set.of()));
        if (said.charAt(0) == 'T') return known.contains(rest) ? "K" + rest : "N";
        if (said.charAt(0) != 'C') return "N";
        long now = SystemClock.elapsedRealtime();
        if (now < restUntil) return "W";
        if (!rest.equals(code)) {
            if (++misses < TRIES) return "N";
            misses = 0;
            restUntil = now + REST_MS;
            code = freshCode();
            return "W";
        }
        misses = 0;
        code = freshCode();
        if (known.size() >= MOST_PHONES) known.clear();
        String key = String.format(Locale.US, "%016x", random.nextLong());
        known.add(key);
        prefs.edit().putStringSet("phones", known).apply();
        return "K" + key;
    }

    // ---- everything beyond single keys: a letter and its value in, a short answer out ----

    /** Bluetooth lets a value be 512 bytes at most; longer answers are fetched in pieces, the last one shorter than this. */
    private static final int PIECE = 480;

    private byte[] command(String said) {
        String rest = said.substring(1);
        try {
            switch (said.charAt(0)) {
                case 'v': return text("V2");
                case 's': return text(status());
                case 'a': return apps(Integer.parseInt(rest));
                case 'i': return picture(rest);
                case 'x': return text(type(rest));
                case 'e': return text(enterKey());
                case 'o': awake(() -> open(rest)); break;
                case 'g': awake(() -> go(rest)); break;
                case 'l': volumeTo(Integer.parseInt(rest)); break;
                case 'k': seek(Long.parseLong(rest), false); break;
                case 'j': seek(Long.parseLong(rest) * 1000, true); break;
                case 'z':
                    int minutes = Math.max(0, Math.min(240, Integer.parseInt(rest)));
                    main.post(() -> HomeKeyService.sleepIn(minutes));
                    break;
                default: return text("?"); // a newer page than this TV knows
            }
            return text("OK");
        } catch (RuntimeException wrong) {
            Log.w("NanOS", "phone remote", wrong);
            return text("?");
        }
    }

    private static byte[] text(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static byte[] piece(byte[] all, int from) {
        return from < 0 || from >= all.length ? new byte[0] : java.util.Arrays.copyOfRange(all, from, Math.min(all.length, from + PIECE));
    }

    private static String shorter(String s, int most) { return s == null ? "" : s.length() > most ? s.substring(0, most - 1) + "…" : s; }

    private String status() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("on", power.isInteractive());
            o.put("v", Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
            o.put("m", audio.isStreamMute(AudioManager.STREAM_MUSIC));
            o.put("z", HomeKeyService.sleepMinutesLeft());
            o.put("e", field());
            HomeActivity home = HomeActivity.live;
            if (home != null && home.media.title != null) {
                o.put("t", shorter(home.media.title, 60));
                o.put("a", shorter(home.media.artist, 40));
                o.put("p", home.media.playing);
                o.put("at", home.media.position() / 1000);
                o.put("len", home.media.durationMs / 1000);
            }
        } catch (org.json.JSONException never) {
            return "{}";
        }
        return o.toString();
    }

    private byte[] apps(int from) {
        if (from == 0) {
            StringBuilder b = new StringBuilder();
            HomeActivity home = HomeActivity.live;
            if (home != null) for (AppStore.App a : new java.util.ArrayList<>(home.apps)) {
                b.append(a.key).append('\t').append(a.label.replaceAll("[\t\n]", " ")).append('\n');
            }
            list = text(b.toString());
        }
        return piece(list, from);
    }

    /** "offset:key", the app's banner made small. */
    private byte[] picture(String what) {
        int colon = what.indexOf(':'), from = Integer.parseInt(what.substring(0, colon));
        String key = what.substring(colon + 1);
        byte[] made = pictures.get(key);
        if (made == null || from == 0) {
            made = new byte[0];
            HomeActivity home = HomeActivity.live;
            if (home != null) for (AppStore.App a : new java.util.ArrayList<>(home.apps)) {
                if (!a.key.equals(key) || a.art == null) continue;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                android.graphics.Bitmap.createScaledBitmap(a.art, 160, 96, true).compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 55, out);
                made = out.toByteArray();
            }
            pictures.put(key, made);
        }
        byte[] p = piece(made, from);
        if (p.length < PIECE) pictures.remove(key);
        return p;
    }

    /** The screen first, if it is off. */
    private void awake(Runnable then) {
        if (power.isInteractive()) { main.post(then); return; }
        wake();
        main.postDelayed(then, 1800);
    }

    private void open(String key) {
        if (key.equals(AppStore.SETTINGS)) { HomeActivity.ask("settings"); return; }
        HomeActivity home = HomeActivity.live;
        try {
            launch(home != null ? home.store.intent(key) : AppStore.launchIntent(keys.getPackageManager(), key));
        } catch (RuntimeException e) { // not an app's name
            Log.w("NanOS", "phone remote", e);
        }
    }

    private void go(String where) {
        if (where.equals("android")) launch(new Intent(android.provider.Settings.ACTION_SETTINGS));
        else HomeActivity.ask(where);
    }

    private void launch(Intent i) {
        if (i == null) return;
        try {
            keys.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w("NanOS", "phone remote", e);
        }
    }

    private void volumeTo(int percent) {
        int most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(Math.max(0, Math.min(100, percent)) * most / 100f), AudioManager.FLAG_SHOW_UI);
    }

    private void seek(long ms, boolean relative) {
        main.post(() -> {
            HomeActivity home = HomeActivity.live;
            if (home != null && home.media.seek(relative ? home.media.position() + ms : ms)) return;
            if (relative) media(ms < 0 ? KeyEvent.KEYCODE_MEDIA_REWIND : KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        });
    }

    // Typing goes through Android's input method for accessibility services, which reads nothing from the screen.

    /** 0 no text field, 1 a text field, 2 a password, which must not travel over this open connection. */
    private int field() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 0;
        android.accessibilityservice.InputMethod m = keys.getInputMethod();
        if (m == null || !m.getCurrentInputStarted() || m.getCurrentInputConnection() == null) return 0;
        android.view.inputmethod.EditorInfo info = m.getCurrentInputEditorInfo();
        int type = info == null ? 0 : info.inputType, kind = type & (android.text.InputType.TYPE_MASK_CLASS | android.text.InputType.TYPE_MASK_VARIATION);
        boolean secret = kind == (android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || kind == (android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || kind == (android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || kind == (android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        return secret ? 2 : 1;
    }

    /** "3:abc" takes away three letters before the cursor and puts abc there. */
    private String type(String what) {
        int now = field(), colon = what.indexOf(':'), gone = Integer.parseInt(what.substring(0, colon));
        if (now != 1) return now == 2 ? "P" : "N";
        main.post(() -> {
            android.accessibilityservice.InputMethod.AccessibilityInputConnection to = keys.getInputMethod().getCurrentInputConnection();
            if (to == null) return;
            // The TV's keyboard underlines the last word as unfinished, and deleting would skip over it. This ends that.
            if (gone > 0) {
                to.commitText("", 1, null);
                to.deleteSurroundingText(gone, 0);
            }
            if (colon + 1 < what.length()) to.commitText(what.substring(colon + 1), 1, null);
        });
        return "OK";
    }

    private String enterKey() {
        int now = field();
        if (now == 0) return "N";
        main.post(() -> {
            android.accessibilityservice.InputMethod m = keys.getInputMethod();
            android.accessibilityservice.InputMethod.AccessibilityInputConnection to = m.getCurrentInputConnection();
            if (to == null) return;
            int action = m.getCurrentInputEditorInfo().imeOptions & android.view.inputmethod.EditorInfo.IME_MASK_ACTION;
            if (action > android.view.inputmethod.EditorInfo.IME_ACTION_NONE) { to.performEditorAction(action); return; }
            to.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            to.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        });
        return "OK";
    }

    private void press(int key) {
        if (key == 14) {
            if (power.isInteractive()) act(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN); else wake();
            return;
        }
        if (!power.isInteractive()) { wake(); return; }
        switch (key) {
            case 1: act(AccessibilityService.GLOBAL_ACTION_DPAD_UP); break;
            case 2: act(AccessibilityService.GLOBAL_ACTION_DPAD_DOWN); break;
            case 3: act(AccessibilityService.GLOBAL_ACTION_DPAD_LEFT); break;
            case 4: act(AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT); break;
            case 5: act(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER); break;
            case 6: act(AccessibilityService.GLOBAL_ACTION_BACK); break;
            case 7: main.post(HomeKeyService::goHome); break;
            case 8: media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); break;
            case 9: media(KeyEvent.KEYCODE_MEDIA_NEXT); break;
            case 10: media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); break;
            case 11: volume(AudioManager.ADJUST_RAISE); break;
            case 12: volume(AudioManager.ADJUST_LOWER); break;
            case 13: volume(AudioManager.ADJUST_TOGGLE_MUTE); break;
            default: // a newer page than this TV knows
        }
    }

    private void act(int action) { keys.performGlobalAction(action); }

    private void media(int keyCode) {
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }

    private void volume(int direction) {
        audio.adjustSuggestedStreamVolume(direction, AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI);
    }

    private void wake() {
        try {
            keys.startActivity(new Intent(keys, WakeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException e) {
            Log.w("NanOS", "phone remote", e);
        }
    }
}
