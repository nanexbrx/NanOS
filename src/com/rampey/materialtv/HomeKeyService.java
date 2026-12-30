package com.rampey.materialtv;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Google TV ignores a different default Home app, so this sends the remote's Home button here, and also
 * steps in whenever the stock home screen (Google TV's, or classic Android TV's) comes to the front, after boot or
 * when an app exits to Home.
 * It also presses the keys of the phone remote (PhoneRemote).
 * It reads no screen content and sends nothing anywhere.
 */
public class HomeKeyService extends AccessibilityService {

    private static final String GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx";
    private static final String ANDROID_TV_HOME = "com.google.android.tvlauncher";
    private long lastOpen;
    // If this home screen fails to open, hand Home back to Google TV for a minute, then try again (a single failure,
    // e.g. right after an update, must not disable the Home button for good).
    private long cannotOpenUntil;

    @Override protected boolean onKeyEvent(KeyEvent event) {
        if (blocked() || event.getKeyCode() != KeyEvent.KEYCODE_HOME) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openHome();
        return true;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (blocked() || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        CharSequence cls = event.getClassName();
        if (pkg == null || cls == null) return;
        String c = cls.toString();
        if ((GOOGLE_TV_HOME.contentEquals(pkg) && c.endsWith(".HomeActivity"))
                || (ANDROID_TV_HOME.contentEquals(pkg) && c.endsWith(".MainActivity"))) {
            openHome();
        }
    }

    private boolean blocked() {
        return SystemClock.elapsedRealtime() < cannotOpenUntil;
    }

    private void openHome() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastOpen < 700) return;
        lastOpen = now;
        tryOpen(0);
    }

    private final android.os.Handler retry = new android.os.Handler(android.os.Looper.getMainLooper());

    private void tryOpen(int attempt) {
        Intent home = new Intent(this, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try {
            startActivity(home);
        } catch (RuntimeException e) {
            if (attempt < 2) {
                retry.postDelayed(() -> tryOpen(attempt + 1), attempt == 0 ? 600 : 1500);
                return;
            }
            // Still failing: hand Home back to Google TV for a minute, then try again.
            cannotOpenUntil = SystemClock.elapsedRealtime() + 60_000;
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    }

    // ---- power and sleep timer, used by quick controls ----

    private static HomeKeyService live;
    private static long sleepAt;
    private static int sleepChoice;
    private final Runnable sleep = () -> { sleepAt = 0; sleepChoice = 0; performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); };

    private PhoneRemote phone;

    static void goHome() {
        if (live != null) live.openHome();
    }

    /** After its switch or its permission changed. False when this service is not switched on. */
    static boolean phoneRemoteChanged() {
        if (live == null) return false;
        live.phone.refresh();
        return true;
    }

    static void forgetPhones() {
        if (live != null) live.phone.forgetPhones();
    }

    static boolean running() {
        return live != null;
    }

    /** Turn the screen off, as the remote's power button does. False when this service is not switched on. */
    static boolean sleepNow() {
        return live != null && live.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    /** Zero cancels. The timer lives here because this service keeps running while other apps are on screen. */
    static boolean sleepIn(int minutes) {
        if (live == null) return false;
        live.retry.removeCallbacks(live.sleep);
        sleepChoice = minutes;
        sleepAt = minutes == 0 ? 0 : SystemClock.elapsedRealtime() + minutes * 60_000L;
        if (minutes > 0) live.retry.postDelayed(live.sleep, minutes * 60_000L);
        return true;
    }

    static int sleepChoice() {
        return sleepChoice;
    }

    static int sleepMinutesLeft() {
        return sleepAt == 0 ? 0 : (int) Math.max(1, (sleepAt - SystemClock.elapsedRealtime() + 59_999) / 60_000);
    }

    @Override public boolean onUnbind(Intent intent) {
        retry.removeCallbacks(sleep);
        if (phone != null) phone.close();
        phone = null;
        live = null;
        sleepAt = 0;
        sleepChoice = 0;
        return super.onUnbind(intent);
    }

    @Override protected void onServiceConnected() {
        if (phone != null) phone.close();
        phone = new PhoneRemote(this);
        live = this;
        phone.refresh();
        // The system binds this service a moment after boot, when Google TV's home screen is already up and has
        // sent its last window event. In the first minutes after boot, bring this home screen up directly.
        if (SystemClock.elapsedRealtime() < 5 * 60_000) openHome();
    }

    @Override public void onInterrupt() {
    }
}
