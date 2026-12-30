package com.rampey.materialtv;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.webkit.CookieManager;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the camera sign-in alive. Tuya's site forgets a sign-in 60 hours after its last visit, so NanOS makes a short
 * visit twice a day, also in standby where the TV allows it. Plain HTTP on purpose: waking the web engine for this
 * would cost memory the TV does not have.
 */
public final class CctvSession extends JobService {
    private static final int JOB = 7;
    private static final long EVERY_MS = 12 * 3_600_000L, STALE_MS = 6 * 3_600_000L;
    private static final Object ONE = new Object();

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cctv", Context.MODE_PRIVATE); }

    /** The web engine has just shown the cameras, so its sign-in is good: note it for the visits in between. */
    static void remember(Context c, String host, String agent) {
        String cookies = CookieManager.getInstance().getCookie("https://" + host + "/");
        CookieManager.getInstance().flush();
        if (cookies == null) return;
        prefs(c).edit().putString("session", cookies).putString("host", host).putString("agent", agent)
                .putLong("renewed", System.currentTimeMillis()).remove("fresh").apply();
        schedule(c);
    }

    static void forget(Context c) {
        prefs(c).edit().remove("session").remove("fresh").remove("renewed").apply();
        c.getSystemService(JobScheduler.class).cancel(JOB);
    }

    /** Hands the web engine the later expiry dates that the visits brought back. */
    static void restore(Context c) {
        String host = prefs(c).getString("host", "");
        Set<String> fresh = prefs(c).getStringSet("fresh", null);
        if (fresh == null || host.isEmpty()) return;
        for (String cookie : fresh) CookieManager.getInstance().setCookie("https://" + host + "/", cookie);
    }

    /** Does nothing without a sign-in or shortly after a visit. */
    static void check(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getString("session", null) == null) return;
        schedule(c);
        if (Math.abs(System.currentTimeMillis() - p.getLong("renewed", 0)) < STALE_MS) return;
        Context app = c.getApplicationContext();
        new Thread(() -> visit(app), "cctv-session").start();
    }

    private static void schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs.getPendingJob(JOB) != null) return;
        jobs.schedule(new JobInfo.Builder(JOB, new ComponentName(c, CctvSession.class))
                .setPeriodic(EVERY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
    }

    @Override public boolean onStartJob(JobParameters job) {
        new Thread(() -> { visit(getApplicationContext()); jobFinished(job, false); }, "cctv-session").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters job) { return true; }

    /** The Cookie line with one name=value put in or replaced. */
    private static String with(String cookies, String pair) {
        String name = pair.substring(0, pair.indexOf('=') + 1);
        StringBuilder out = new StringBuilder(pair);
        for (String old : cookies.split("; ")) if (!old.startsWith(name)) out.append("; ").append(old);
        return out.toString();
    }

    private static void visit(Context c) {
        synchronized (ONE) {
            SharedPreferences p = prefs(c);
            String session = p.getString("session", null), host = p.getString("host", "");
            if (session == null || !host.endsWith(".ismartlife.me")) return;
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) new URL("https://" + host + "/api/new/common/homeList").openConnection();
                h.setInstanceFollowRedirects(false);
                h.setConnectTimeout(10_000);
                h.setReadTimeout(15_000);
                h.setRequestMethod("POST");
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json;charset=utf-8");
                h.setRequestProperty("User-Agent", p.getString("agent", "Mozilla/5.0"));
                h.setRequestProperty("Cookie", session);
                Matcher csrf = Pattern.compile("(?:^|; )csrf-token=([^;]+)").matcher(session);
                if (csrf.find()) h.setRequestProperty("csrf-token", java.net.URLDecoder.decode(csrf.group(1), "UTF-8"));
                h.getOutputStream().write('{');
                h.getOutputStream().write('}');
                int code = h.getResponseCode();
                boolean good = false;
                if (code == 200) {
                    // Only whether it worked matters; the answer itself is not kept.
                    try (InputStream in = h.getInputStream()) { good = new String(in.readAllBytes(), "UTF-8").contains("\"success\":true"); }
                }
                if (good) {
                    Set<String> fresh = new HashSet<>();
                    for (Map.Entry<String, List<String>> e : h.getHeaderFields().entrySet()) {
                        if ("set-cookie".equalsIgnoreCase(e.getKey())) fresh.addAll(e.getValue());
                    }
                    // Unless the viewer signed out, or in again, in the meantime.
                    if (session.equals(p.getString("session", null))) {
                        for (String cookie : fresh) session = with(session, cookie.split(";", 2)[0]);
                        p.edit().putString("session", session).putStringSet("fresh", fresh).putLong("renewed", System.currentTimeMillis()).apply();
                    }
                }
                // Anything else is left to the camera page, which knows for sure whether to ask for the code again.
                Log.i("NanOS", good ? "CCTV: sesi diperpanjang" : "CCTV: sesi tidak diperpanjang, jawaban " + code);
            } catch (IOException | RuntimeException offline) {
                Log.i("NanOS", "CCTV: sesi belum diperpanjang, " + offline.getClass().getSimpleName());
            } finally {
                if (h != null) h.disconnect();
            }
        }
    }
}
