package com.rampey.materialtv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live Bardi cameras from any house, as a tab of quick controls. Everything here is NanOS's own drawing except the
 * moving picture: that comes from assets/cctv.html, served under the address of Tuya's camera site so the sign-in made
 * there applies. The first time, the site's QR code is copied into the panel to scan with the Bardi app.
 * The web engine goes as soon as another app opens, because the TV has little memory to spare.
 */
@SuppressLint("ViewConstructor")
final class CctvPanel extends FrameLayout {
    private static final String HOST = "protect-us.ismartlife.me", DOMAIN = ".ismartlife.me", OURS = "/nanos";
    // The site is made for computers, so ask for that version.
    private static final String AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/%s Safari/537.36";
    /** Finds the QR code on Tuya's sign-in page and hands over its picture whenever it changes. */
    private static final String FIND_CODE = "(function(){if(window.nanosCode)return;window.nanosCode=1;var last='';setInterval(function(){"
            + "var s='',c=document.querySelector('canvas');"
            + "if(c&&c.width>60&&Math.abs(c.width-c.height)<4){try{s=c.toDataURL('image/png')}catch(e){}}"
            + "else{var i=document.querySelector('img[src^=\"data:image/png\"]');if(i)s=i.src}"
            + "if(s&&s!==last){last=s;NanOS.code(s)}},500)})()";
    private static final float X = 428, Y = 131, W = 1040, H = 585, LIST = 1492, ROW_W = 360, ROW = 62, STEP = 70, HEAD = 40;

    /** Each camera's last picture, to look at while it connects. Never written to storage. */
    private static final Map<String, String> STILLS = Collections.synchronizedMap(new HashMap<>());

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final Runnable frosted;
    private final FrameLayout tile, login, list;
    private final TextView name, status;
    private final ImageView code;
    private final List<Camera> cameras = new ArrayList<>();
    private WebView web;
    private int at;
    private boolean full, showing, signedOut;

    /** @param frosted called when there is new glass to give a backdrop */
    CctvPanel(Context c, Runnable frosted) {
        super(c);
        this.frosted = frosted;
        prefs = prefs(c);
        setClipChildren(false);
        list = Ui.layer(c);
        addView(list, Ui.fill());

        tile = new FrameLayout(c);
        tile.setBackgroundColor(0xB3101218);
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), full ? 0 : Ui.p(36)); }
        });
        status = Ui.text(c, "", 30, 0xE6FFFFFF, 600);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(Ui.p(90), 0, Ui.p(90), 0);
        tile.addView(status, Ui.fill());
        name = Ui.text(c, "", 28, 0xFFFFFFFF, 700);
        name.setShadowLayer(Ui.p(8), 0, Ui.p(1), 0xCC000000);
        Ui.put(tile, name, 34, 22, 900, 44);

        login = Ui.layer(c);
        login.setVisibility(GONE);
        code = new ImageView(c);
        code.setBackgroundColor(0xFFFFFFFF);
        code.setPadding(Ui.p(24), Ui.p(24), Ui.p(24), Ui.p(24));
        code.setContentDescription("Kode QR untuk masuk");
        Ui.put(login, code, 590, 92, 400, 400);
        Ui.put(login, Ui.text(c, "Hubungkan CCTV", 44, 0xFFFFFFFF, 700), 60, 150, 510, 60);
        TextView steps = Ui.text(c, "Buka aplikasi Bardi di HP, pindai kode ini, lalu setujui.\n\nTekan OK untuk kode baru.", 28, 0xD9FFFFFF, 500);
        steps.setSingleLine(false);
        steps.setLineSpacing(Ui.p(8), 1f);
        steps.setGravity(Gravity.TOP);
        Ui.put(login, steps, 60, 230, 490, 260);
        tile.addView(login, Ui.fill());
        Ui.put(this, tile, X, Y, W, H);
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cctv", Context.MODE_PRIVATE); }

    static void signOut(Context c, Runnable done) {
        CctvSession.forget(c);
        prefs(c).edit().clear().apply();
        STILLS.clear();
        WebStorage.getInstance().deleteAllData();
        CookieManager.getInstance().removeAllCookies(x -> { CookieManager.getInstance().flush(); done.run(); });
    }

    /** Leaves the controls it was in, ready to be put in new ones. */
    void park() {
        if (full) fill(false);
        setVisibility(GONE);
        if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
    }

    List<GlassView> glass() {
        List<GlassView> out = new ArrayList<>();
        for (Camera c : cameras) out.add(c.glass);
        return out;
    }

    // ---- remote ----

    /** Down from the bar. */
    void enter() { if (!cameras.isEmpty()) cameras.get(at).requestFocus(); }

    /** False when the focus should go back up to the bar. */
    boolean move(int dx, int dy) {
        int n = cameras.size();
        if (n == 0) return false;
        if (full) {
            if (dx != 0) watch(Math.floorMod(at + dx, n));
            return true;
        }
        if (at + dy < 0) return false;
        if (dy != 0 && at + dy < n) cameras.get(at + dy).requestFocus();
        return true;
    }

    /** OK on the bar: a new code, or another try. */
    void retry() {
        if (!cameras.isEmpty() || !showing) return;
        if (web == null) start(); else load(signedOut ? "/login" : OURS);
    }

    boolean back() {
        if (!full) return false;
        fill(false);
        return true;
    }

    private void fill(boolean on) {
        full = on;
        LayoutParams lp = (LayoutParams) tile.getLayoutParams();
        lp.width = Ui.p(on ? 1920 : W);
        lp.height = Ui.p(on ? 1080 : H);
        lp.leftMargin = Ui.p(on ? 0 : X);
        lp.topMargin = Ui.p(on ? 0 : Y);
        tile.setLayoutParams(lp);
        tile.setBackgroundColor(on ? 0xFF000000 : 0xB3101218);
        tile.setTranslationZ(on ? 4 : 0);
        tile.invalidateOutline();
        run("Viewer.sharpen(" + on + ")");
    }

    private void watch(int i) {
        at = i;
        Camera c = cameras.get(i);
        if (!c.isFocused() && full) c.requestFocus();
        name.setText(c.home + " · " + c.title);
        play();
    }

    private void play() { if (showing) run("Viewer.show(" + at + "," + full + ")"); }

    private void run(String script) { if (web != null) web.evaluateJavascript(script, null); }

    // ---- the web engine comes and goes with the panel ----

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible == showing || handler == null) return;
        showing = visible;
        handler.removeCallbacks(release);
        if (tile != null) tile.setKeepScreenOn(visible);
        if (!visible) {
            run("if(window.NanOS&&typeof Viewer!='undefined')Viewer.halt()");
            // Ready for a quick return; when another app opens, releaseSoon() gives it the memory.
            handler.postDelayed(release, 45_000);
        } else if (web == null) {
            start();
        } else if (!cameras.isEmpty()) {
            play();
        }
    }

    private final Runnable release = this::release;

    /** Once the camera has had its goodbye. */
    void releaseSoon() {
        if (web == null) return;
        run("if(window.NanOS&&typeof Viewer!='undefined')Viewer.halt()");
        handler.removeCallbacks(release);
        handler.postDelayed(release, 400);
    }

    void release() {
        handler.removeCallbacks(release);
        if (web == null) return;
        tile.removeView(web);
        web.destroy();
        web = null;
        CookieManager.getInstance().flush();
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void start() {
        status.setText("Memuat kamera…");
        try {
            web = new WebView(getContext());
        } catch (RuntimeException e) {
            status.setText("Android System WebView tidak ada di TV ini.");
            return;
        }
        web.setBackgroundColor(0);
        web.setFocusable(false);
        web.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        web.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        Matcher m = Pattern.compile("Chrome/([0-9.]+)").matcher(s.getUserAgentString());
        s.setUserAgentString(String.format(AGENT, m.find() ? m.group(1) : "120.0.0.0"));
        web.setWebViewClient(new Client());
        web.addJavascriptInterface(new Messages(web), "NanOS");
        tile.addView(web, 0, Ui.fill());
        CctvSession.restore(getContext());
        load(OURS);
    }

    private void load(String path) {
        if (web != null) web.loadUrl("https://" + prefs.getString("host", HOST) + path);
    }

    private void askSignIn() {
        signedOut = true;
        long renewed = prefs.getLong("renewed", 0);
        note("diminta masuk lagi" + (renewed == 0 ? "" : ", " + (System.currentTimeMillis() - renewed) / 3_600_000 + " jam setelah sesi terakhir baik"));
        CctvSession.forget(getContext());
        clear();
        name.setText("");
        status.setText("Menyiapkan kode QR…");
        // Drop what is left of an old sign-in, or the site would send us straight back here.
        CookieManager.getInstance().removeAllCookies(done -> load("/login"));
    }

    private void clear() {
        // Leave no focus behind on a row that goes away.
        if (findFocus() != null) ((View) getParent()).findViewWithTag("cctv").requestFocus();
        cameras.clear();
        list.removeAllViews();
    }

    private void show(String json) {
        List<String[]> found = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                found.add(new String[]{o.getString("home"), o.getString("name"), o.optBoolean("online", true) ? "" : "Offline"});
            }
        } catch (JSONException e) { /* same as none */ }
        signedOut = false;
        login.setVisibility(GONE);
        boolean focused = findFocus() != null;
        int before = at;
        clear();
        if (found.isEmpty()) { status.setText("Tidak ada kamera di akun ini."); return; }
        float y = Y;
        String home = null;
        for (String[] f : found) {
            if (!f[0].equals(home)) {
                home = f[0];
                Ui.put(list, Ui.text(getContext(), home, 22, 0xB3FFFFFF, 600), LIST + 24, y, ROW_W - 40, HEAD - 6);
                y += HEAD;
            }
            Camera c = new Camera(getContext(), cameras.size(), home, f[1], f[2], y);
            cameras.add(c);
            Ui.put(list, c, LIST, y, ROW_W, ROW);
            y += STEP;
        }
        scroll(0);
        frosted.run();
        at = Math.min(before, cameras.size() - 1);
        if (focused) cameras.get(at).requestFocus();
        watch(at);
    }

    /** Keeps the focused camera above the dock when an account has more than fit. */
    private void scroll(float y) {
        float up = Math.max(0, y + ROW - (Y + 620));
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            float top = ((LayoutParams) v.getLayoutParams()).topMargin / Ui.scale - up;
            v.setTranslationY(-Ui.p(up));
            v.setAlpha(top < Y - 2 || top + ROW > Y + 625 ? 0f : 1f);
        }
    }

    private final class Messages {
        private final WebView from;
        Messages(WebView from) { this.from = from; }

        private void on(Runnable r) { handler.post(() -> { if (from == web) r.run(); }); }

        @JavascriptInterface public void cameras(String json) { on(() -> show(json)); }
        /** Tuya has just accepted the sign-in. */
        @JavascriptInterface public void signedIn() {
            on(() -> CctvSession.remember(getContext(), prefs.getString("host", HOST), web.getSettings().getUserAgentString()));
        }
        @JavascriptInterface public void signedOut() { on(CctvPanel.this::askSignIn); }
        @JavascriptInterface public void status(String s) { on(() -> status.setText(s)); }
        @JavascriptInterface public void log(String s) { note(s); }
        @JavascriptInterface public void keep(String camera, String picture) { STILLS.put(camera, picture); }
        @JavascriptInterface public String still(String camera) { return STILLS.getOrDefault(camera, ""); }
        @JavascriptInterface public void code(String png) {
            byte[] b;
            try {
                b = Base64.decode(png.substring(png.indexOf(',') + 1), Base64.DEFAULT);
            } catch (IllegalArgumentException e) { return; }
            Bitmap picture = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (picture == null) return;
            on(() -> {
                if (!signedOut) return;
                code.setImageBitmap(picture);
                status.setText("");
                login.setVisibility(VISIBLE);
            });
        }
    }

    private final class Client extends WebViewClient {
        /** Only Tuya's camera site opens here. */
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return r.isForMainFrame() && !tuya(r.getUrl());
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            String path = u.getPath();
            if (!tuya(u) || path == null || !path.startsWith(OURS)) return null;
            try {
                if (path.equals(OURS)) return new WebResourceResponse("text/html", "utf-8", getContext().getAssets().open("cctv.html"));
                if (path.equals(OURS + "/cctv.js")) return new WebResourceResponse("text/javascript", "utf-8", getContext().getAssets().open("cctv.js"));
            } catch (IOException e) { /* say it is not there */ }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        /** The site moves on by itself once the code is scanned, sometimes without loading a new page. */
        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
            Uri u = Uri.parse(url);
            String path = u.getPath() == null ? "" : u.getPath();
            // Tuya's own pages stay out of sight; only the code is copied from them.
            v.setAlpha(path.equals(OURS) ? 1f : 0f);
            if (v != web || path.equals(OURS) || path.startsWith("/login") || !tuya(u)) return;
            prefs.edit().putString("host", u.getHost()).apply();
            CookieManager.getInstance().flush();
            login.setVisibility(GONE);
            status.setText("Memuat kamera…");
            load(OURS);
        }

        @Override public void onPageFinished(WebView v, String url) {
            String path = Uri.parse(url).getPath();
            if (path != null && path.startsWith("/login")) v.evaluateJavascript(FIND_CODE, null);
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            if (v == web) {
                note("mesin kamera berhenti, " + (d.didCrash() ? "rusak" : "memori habis") + (showing ? ", sedang ditonton" : ""));
                release();
                clear();
                status.setText("Memori TV tidak cukup untuk CCTV. Tekan OK pada ikon CCTV untuk coba lagi.");
            }
            return true;
        }
    }

    /** Timings and failures only, no names or ids; the TV's own log forgets within minutes. */
    private void note(String s) {
        android.util.Log.i("NanOS", "CCTV: " + s);
        File f = new File(getContext().getExternalFilesDir(null), "cctv.log");
        try (FileWriter w = new FileWriter(f, f.length() < 40_000)) {
            w.write(String.format(Locale.ROOT, "%tF %<tT %s\n", System.currentTimeMillis(), s));
        } catch (IOException e) { /* only a log */ }
    }

    private static boolean tuya(Uri u) {
        return "https".equals(u.getScheme()) && u.getHost() != null && u.getHost().endsWith(DOMAIN);
    }

    private final class Camera extends FrameLayout {
        final int index;
        final String home, title;
        final float y;
        final GlassView glass;
        final TextView label, note;

        Camera(Context c, int index, String home, String title, String state, float y) {
            super(c);
            this.index = index;
            this.home = home;
            this.title = title;
            this.y = y;
            setFocusable(true);
            setClickable(true);
            setDefaultFocusHighlightEnabled(false);
            setContentDescription("Kamera " + title + ", " + home + (state.isEmpty() ? "" : ", " + state));
            setOnClickListener(v -> fill(!full));
            glass = new GlassView(c, LIST, y, ROW_W, ROW, ROW / 2, 0.55f, 0.24f);
            addView(glass, Ui.fill());
            label = Ui.text(c, title, 25, 0xFFFFFFFF, 600);
            Ui.put(this, label, 26, 0, state.isEmpty() ? 308 : 210, ROW);
            note = Ui.text(c, state, 19, 0x99FFFFFF, 500);
            note.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            Ui.put(this, note, 236, 0, 100, ROW);
        }

        @Override protected void onFocusChanged(boolean on, int direction, Rect previous) {
            super.onFocusChanged(on, direction, previous);
            glass.setLit(on ? 1f : 0f);
            label.setTextColor(on ? 0xFF191B1E : 0xFFFFFFFF);
            note.setTextColor(on ? 0x99191B1E : 0x99FFFFFF);
            setTranslationZ(on ? 1 : 0);
            animate().scaleX(on ? 1.05f : 1f).scaleY(on ? 1.05f : 1f).setInterpolator(Ui.EASE).setDuration(155).start();
            if (!on) return;
            scroll(y);
            if (index != at) watch(index);
        }
    }
}
