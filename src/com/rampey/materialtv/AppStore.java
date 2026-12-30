package com.rampey.materialtv;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The tiles: which apps there are, their order (the first six are the dock), and their pictures. */
final class AppStore {
    static final String SETTINGS = "nanos:settings";
    static final int COLUMNS = 6;
    private static final int ART_W = 305, ART_H = 183;

    static final class App {
        final String key, label;
        final Bitmap art;

        App(String key, String label, Bitmap art) {
            this.key = key;
            this.label = label;
            this.art = art;
        }
    }

    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "com.google.android.tungsten.setupwraith"));

    private final Context context;
    private final PackageManager pm;
    private final SharedPreferences prefs;
    private final Map<String, App> cache = new HashMap<>();

    AppStore(Context c, SharedPreferences prefs) {
        context = c;
        pm = c.getPackageManager();
        this.prefs = prefs;
    }

    static Intent launchIntent(PackageManager pm, String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        return i != null ? i : pm.getLaunchIntentForPackage(pkg);
    }

    Intent intent(String key) {
        if (key.startsWith("input:")) return passthrough(key.substring(6));
        return launchIntent(pm, key);
    }

    static Intent passthrough(String inputId) {
        return new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(inputId));
    }

    /** Everything visible, in the saved order; new apps go to the end. Slow (reads labels and banners): worker only. */
    synchronized List<App> load() {
        Map<String, App> found = new LinkedHashMap<>();
        found.put(SETTINGS, new App(SETTINGS, "Pengaturan", settingsArt()));
        for (TvInputInfo in : inputs(context)) {
            // Only devices that announce their own name over HDMI-CEC, such as a console, earn a tile.
            if (in.getType() == TvInputInfo.TYPE_HDMI && in.getParentId() != null) {
                String key = "input:" + in.getId();
                found.put(key, new App(key, label(in), iconArt(context.getDrawable(R.drawable.ic_gamepad), label(in), 0xFF24508F, true)));
            }
        }
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                String pkg = r.activityInfo.packageName;
                if (found.containsKey(pkg) || pkg.equals(context.getPackageName()) || SKIP.contains(pkg)) continue;
                App app = cache.get(pkg + stamp(pkg));
                if (app == null) {
                    app = new App(pkg, String.valueOf(r.loadLabel(pm)), appArt(r));
                    cache.put(pkg + stamp(pkg), app);
                }
                found.put(pkg, app);
            }
        }
        List<String> order = strings("nanos_order");
        if (order.isEmpty()) order = firstOrder(found);
        Set<String> hidden = new HashSet<>(strings("nanos_hidden"));
        List<App> out = new ArrayList<>();
        for (String key : order) {
            App a = found.remove(key);
            if (a != null && !hidden.contains(key)) out.add(a);
        }
        for (App a : found.values()) if (!hidden.contains(a.key)) out.add(a);
        return out;
    }

    /** The first run keeps the dock chosen in GlassTV, then lists the rest by use and name; settings closes the dock. */
    private List<String> firstOrder(Map<String, App> found) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        List<String> dock = strings("selected_dock_apps");
        for (String key : strings("custom_dock_order")) if (dock.contains(key) && found.containsKey(key)) out.add(key);
        for (String key : dock) if (found.containsKey(key)) out.add(key);
        Map<String, Long> used = new HashMap<>();
        try {
            long now = System.currentTimeMillis();
            for (UsageStats u : context.getSystemService(UsageStatsManager.class)
                    .queryAndAggregateUsageStats(now - 14L * 86_400_000L, now).values())
                used.put(u.getPackageName(), u.getTotalTimeInForeground());
        } catch (RuntimeException noAccess) {
            // Alphabetical then.
        }
        List<App> rest = new ArrayList<>(found.values());
        rest.sort((a, b) -> {
            int byUse = Long.compare(used.getOrDefault(b.key, 0L), used.getOrDefault(a.key, 0L));
            return byUse != 0 ? byUse : a.label.compareToIgnoreCase(b.label);
        });
        for (App a : rest) out.add(a.key);
        out.remove(SETTINGS);
        List<String> list = new ArrayList<>(out);
        list.add(Math.min(COLUMNS - 1, list.size()), SETTINGS);
        saveOrder(list);
        return list;
    }

    /** Visible tiles in their new order; hidden and absent ones keep a place at the end. */
    void saveOrder(List<String> visible) {
        LinkedHashSet<String> all = new LinkedHashSet<>(visible);
        all.addAll(strings("nanos_order"));
        prefs.edit().putString("nanos_order", TextUtils.join("\n", all)).apply();
    }

    void setHidden(String key, boolean hide) {
        LinkedHashSet<String> hidden = new LinkedHashSet<>(strings("nanos_hidden"));
        if (hide) hidden.add(key); else hidden.remove(key);
        prefs.edit().putString("nanos_hidden", TextUtils.join("\n", hidden)).apply();
    }

    List<String> hidden() {
        return strings("nanos_hidden");
    }

    String name(String key) {
        try {
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(key, 0)));
        } catch (PackageManager.NameNotFoundException gone) {
            return key;
        }
    }

    private List<String> strings(String key) {
        String s = prefs.getString(key, "");
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split("\n")));
    }

    private long stamp(String pkg) {
        try {
            return pm.getPackageInfo(pkg, 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException gone) {
            return 0;
        }
    }

    /** HDMI and other sockets the TV exposes; tuner channels are left out. */
    static List<TvInputInfo> inputs(Context c) {
        List<TvInputInfo> out = new ArrayList<>();
        try {
            TvInputManager m = c.getSystemService(TvInputManager.class);
            if (m != null) for (TvInputInfo i : m.getTvInputList()) if (i.isPassthroughInput()) out.add(i);
        } catch (RuntimeException unsupported) {
            out.clear();
        }
        return out;
    }

    static List<TvInputInfo> sockets(Context c) {
        List<TvInputInfo> out = new ArrayList<>();
        for (TvInputInfo i : inputs(c)) if (i.getParentId() == null) out.add(i);
        return out;
    }

    String label(TvInputInfo in) {
        CharSequence custom = in.loadCustomLabel(context), own = in.loadLabel(context);
        return !TextUtils.isEmpty(custom) ? custom.toString() : !TextUtils.isEmpty(own) ? own.toString() : "HDMI";
    }

    private Bitmap appArt(ResolveInfo r) {
        ActivityInfo a = r.activityInfo;
        Drawable banner = null;
        try {
            banner = a.loadBanner(pm);
            if (banner == null) banner = a.applicationInfo.loadBanner(pm);
        } catch (RuntimeException broken) {
            // Fall back to the icon.
        }
        if (banner == null) {
            Drawable icon = r.loadIcon(pm);
            return iconArt(icon, String.valueOf(r.loadLabel(pm)), tint(icon), false);
        }
        int w = Ui.p(ART_W), h = Ui.p(ART_H);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int iw = Math.max(1, banner.getIntrinsicWidth()), ih = Math.max(1, banner.getIntrinsicHeight());
        float s = Math.max(w / (float) iw, h / (float) ih);
        int dw = Math.round(iw * s), dh = Math.round(ih * s);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF24262C);
        banner.setBounds((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2);
        banner.draw(c);
        return b;
    }

    private Bitmap iconArt(Drawable icon, String label, int color, boolean white) {
        int w = Ui.p(ART_W), h = Ui.p(ART_H);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(color);
        int size = Math.round(h * 0.52f), top = Math.round(h * 0.13f);
        icon = icon.mutate();
        if (white) icon.setTint(Color.WHITE);
        icon.setBounds((w - size) / 2, top, (w + size) / 2, top + size);
        icon.draw(c);
        android.text.TextPaint p = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Ui.font(context, 600));
        p.setTextSize(h * 0.15f);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        CharSequence name = TextUtils.ellipsize(label, p, w * 0.88f, TextUtils.TruncateAt.END);
        c.drawText(name.toString(), w / 2f, h * 0.86f, p);
        return b;
    }

    private Bitmap settingsArt() {
        int w = Ui.p(ART_W), h = Ui.p(ART_H);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, 0, h, 0xFFB4B6BC, 0xFF6F7178, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        Drawable gear = context.getDrawable(R.drawable.ic_settings).mutate();
        gear.setTint(0xFFF7F7F9);
        int size = Math.round(h * 0.66f);
        gear.setBounds((w - size) / 2, (h - size) / 2, (w + size) / 2, (h + size) / 2);
        gear.draw(c);
        return b;
    }

    // ---- the logo that fills the screen for an app without recommendations ----

    static final class Logo {
        final Bitmap picture;
        final int color;
        Logo(Bitmap picture, int color) { this.picture = picture; this.color = color; }
    }

    private static final int LOGO = 250;

    /** Works for any app, by what it carries: a sharp icon, else its banner. Slow: worker only. */
    Logo logo(App app) {
        int own = app.key.equals(SETTINGS) || app.key.equals("com.android.tv.settings") ? R.drawable.ic_settings
                : app.key.startsWith("input:") ? R.drawable.ic_gamepad : 0;
        if (own != 0) {
            Drawable d = context.getDrawable(own).mutate();
            d.setTint(0xFFF4F4F2);
            return new Logo(square(d), 0xFF23262B);
        }
        Drawable icon = icon(app.key);
        if (icon instanceof AdaptiveIconDrawable || icon != null && icon.getIntrinsicWidth() >= 180) {
            return new Logo(square(icon), dark(tint(icon)));
        }
        Bitmap art = app.art;
        int back = edge(art), tone = dark(tint(new BitmapDrawable(context.getResources(), art)));
        if (back == 0) return new Logo(round(Bitmap.createScaledBitmap(art, 480, 270, true), 34), tone);
        return new Logo(Bitmap.createScaledBitmap(cut(art, back), 480, 270, true), tone);
    }

    private Drawable icon(String pkg) {
        try {
            ApplicationInfo a = pm.getApplicationInfo(pkg, 0);
            if (a.icon == 0) return null;
            Drawable big = pm.getResourcesForApplication(a).getDrawableForDensity(a.icon, 640, null);
            if (!(big instanceof BitmapDrawable)) return big;
            // A bitmap's own size, before scaling to this screen.
            Bitmap plain = ((BitmapDrawable) big).getBitmap().copy(Bitmap.Config.ARGB_8888, true);
            plain.setDensity(Bitmap.DENSITY_NONE);
            return new BitmapDrawable(null, plain);
        } catch (PackageManager.NameNotFoundException | RuntimeException none) {
            return null; // The banner then.
        }
    }

    private static Bitmap square(Drawable d) {
        Bitmap b = Bitmap.createBitmap(LOGO, LOGO, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (d instanceof AdaptiveIconDrawable) {
            // Its own layers, since the TV would cut a small circle out of them.
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int more = LOGO / 4;
            for (Drawable layer : new Drawable[]{a.getBackground(), a.getForeground()}) {
                if (layer == null) continue;
                layer.setBounds(-more, -more, LOGO + more, LOGO + more);
                layer.draw(c);
            }
            return round(b, 56);
        }
        d.setFilterBitmap(true);
        d.setBounds(0, 0, LOGO, LOGO);
        d.draw(c);
        // An older icon that fills its square gets soft corners like the rest.
        return Color.alpha(b.getPixel(1, 1)) == 255 ? round(b, 56) : b;
    }

    private static Bitmap round(Bitmap b, float radius) {
        Bitmap out = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        new Canvas(out).drawRoundRect(0, 0, b.getWidth(), b.getHeight(), radius, radius, p);
        return out;
    }

    /** The one color all around a banner, or 0 when it has none. */
    private static int edge(Bitmap art) {
        int w = art.getWidth(), h = art.getHeight(), first = art.getPixel(2, 2);
        for (int i = 0; i < 40; i++) {
            int x = 2 + (w - 5) * i / 39, y = 2 + (h - 5) * i / 39;
            for (int c : new int[]{art.getPixel(x, 2), art.getPixel(x, h - 3), art.getPixel(2, y), art.getPixel(w - 3, y)}) {
                if (apart(c, first) > 10) return 0;
            }
        }
        return first | 0xFF000000;
    }

    private static int apart(int a, int b) {
        return Math.max(Math.abs(Color.red(a) - Color.red(b)), Math.max(Math.abs(Color.green(a) - Color.green(b)), Math.abs(Color.blue(a) - Color.blue(b))));
    }

    /** The logo without its banner's color, for use on dark: on a light banner, black and gray ink turns white. */
    private static Bitmap cut(Bitmap art, int back) {
        int w = art.getWidth(), h = art.getHeight();
        int[] px = new int[w * h];
        art.getPixels(px, 0, w, 0, 0, w, h);
        float[] hsv = new float[3];
        boolean light = Color.luminance(back) > 0.5f;
        for (int i = 0; i < px.length; i++) {
            int alpha = Math.min(255, apart(px[i], back) * 2);
            Color.colorToHSV(px[i], hsv);
            px[i] = alpha << 24 | (light && hsv[1] < 0.25f ? 0xF4F4F2 : px[i] & 0xFFFFFF);
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static int dark(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = 0.2f;
        return Color.HSVToColor(hsv);
    }

    /** A calm dark tone in the icon's own hue. */
    private static int tint(Drawable icon) {
        Bitmap b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, 16, 16);
        icon.draw(new Canvas(b));
        float x = 0, y = 0, weight = 0;
        float[] hsv = new float[3];
        for (int i = 0; i < 256; i++) {
            int c = b.getPixel(i % 16, i / 16);
            if (Color.alpha(c) < 128) continue;
            Color.colorToHSV(c, hsv);
            float k = hsv[1] * hsv[2];
            x += Math.cos(Math.toRadians(hsv[0])) * k;
            y += Math.sin(Math.toRadians(hsv[0])) * k;
            weight += k;
        }
        float hue = (float) ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
        return Color.HSVToColor(new float[]{hue, weight < 12 ? 0.08f : 0.55f, 0.36f});
    }
}
