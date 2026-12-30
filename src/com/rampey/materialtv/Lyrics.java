package com.rampey.materialtv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

/** Finds lyrics for a song: LRCLIB first, then LiriQo. Blocking; call it from a worker thread. */
final class Lyrics {
    static final class Line {
        final long timeMs;
        final String text;

        Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    static final class Result {
        final List<Line> lines;
        final boolean synced;

        Result(List<Line> lines, boolean synced) {
            this.lines = lines;
            this.synced = synced;
        }
    }

    private static final String LRCLIB = "https://lrclib.net/api/";
    private static final String LIRIQO = "https://api.liriqo-alfarrizi.my.id/v1/";
    private static final String[] PROVIDERS = {"NetEase Cloud Music", "QQ Music", "KuGou", "Apple Music", "Unison",
            "YouTube Music", "Musixmatch", "LRCLib", "LyricFind"};
    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");

    private Lyrics() { }

    /** Null when no source has this song. Timed lyrics win over plain ones, whichever source they come from. */
    static Result find(String title, String artist, long durationMs) {
        String[] plain = {""};
        List<Line> timed = lrclib(title, artist, durationMs, plain);
        if (timed.isEmpty()) timed = liriqo(title, artist, plain);
        if (!timed.isEmpty()) return new Result(timed, true);
        List<Line> lines = new ArrayList<>();
        for (String row : plain[0].split("\\r?\\n")) if (!row.trim().isEmpty()) lines.add(new Line(0, row.trim()));
        return lines.isEmpty() ? null : new Result(lines, false);
    }

    private static List<Line> lrclib(String title, String artist, long durationMs, String[] plain) {
        try {
            String url = LRCLIB + "get?track_name=" + enc(title);
            if (!artist.isEmpty()) url += "&artist_name=" + enc(artist);
            if (durationMs > 0) url += "&duration=" + Math.max(1, Math.round(durationMs / 1000.0));
            JSONObject hit = new JSONObject(get(url));
            keep(plain, hit, "plainLyrics");
            List<Line> timed = parse(string(hit, "syncedLyrics"));
            if (!timed.isEmpty()) return timed;
        } catch (Exception notFound) {
            // An exact match is rare; the search below is more forgiving.
        }
        List<Line> best = new ArrayList<>();
        try {
            JSONArray hits = new JSONArray(get(LRCLIB + "search?q=" + enc((title + " " + artist).trim())));
            double bestGap = Double.MAX_VALUE;
            for (int i = 0; i < hits.length(); i++) {
                JSONObject hit = hits.getJSONObject(i);
                keep(plain, hit, "plainLyrics");
                List<Line> timed = parse(string(hit, "syncedLyrics"));
                // The version closest in length has the timing that fits.
                double gap = durationMs > 0 ? Math.abs(hit.optDouble("duration", 0) - durationMs / 1000.0) : i;
                if (!timed.isEmpty() && gap < bestGap) {
                    best = timed;
                    bestGap = gap;
                }
            }
        } catch (Exception offline) {
            // Fall through to the next source.
        }
        return best;
    }

    private static List<Line> liriqo(String title, String artist, String[] plain) {
        String query = "title=" + enc(title) + (artist.isEmpty() ? "" : "&artist=" + enc(artist));
        try {
            String id = string(new JSONObject(get(LIRIQO + "search?" + query)), "videoId").trim();
            if (!id.isEmpty()) {
                List<Line> timed = pick(new JSONObject(get(LIRIQO + "lyrics?v=" + enc(id) + "&full=1")), plain);
                if (!timed.isEmpty()) return timed;
            }
        } catch (Exception ignored) {
        }
        try {
            return pick(new JSONObject(get(LIRIQO + "lyrics?" + query)), plain);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private static List<Line> pick(JSONObject json, String[] plain) {
        List<JSONObject> all = new ArrayList<>();
        JSONObject primary = json.optJSONObject("primary");
        if (primary != null) all.add(primary);
        JSONArray tracks = json.optJSONArray("tracks");
        for (int i = 0; tracks != null && i < tracks.length(); i++) {
            if (tracks.optJSONObject(i) != null) all.add(tracks.optJSONObject(i));
        }
        List<JSONObject> ordered = new ArrayList<>();
        for (String provider : PROVIDERS) {
            for (JSONObject t : all) {
                if (string(t, "upstreamProvider").toLowerCase(Locale.ROOT).contains(provider.toLowerCase(Locale.ROOT))) ordered.add(t);
            }
        }
        ordered.addAll(all);
        for (JSONObject t : ordered) {
            keep(plain, t, "plain");
            List<Line> timed = parse(string(t, "lrc"));
            JSONArray rows = t.optJSONArray("timed");
            if (timed.isEmpty() && rows != null) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    String text = string(row, "text").trim();
                    long start = row.optLong("start", -1);
                    if (!text.isEmpty() && start >= 0) timed.add(new Line(start, text));
                }
            }
            if (!timed.isEmpty()) {
                timed.sort((a, b) -> Long.compare(a.timeMs, b.timeMs));
                return timed;
            }
        }
        return new ArrayList<>();
    }

    /** LRC text to lines. A row may carry several timestamps when a line repeats. */
    static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        for (String row : lrc.split("\\r?\\n")) {
            Matcher m = STAMP.matcher(row);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (m.find() && m.start() == end) {
                long ms = 0;
                if (m.group(3) != null) ms = Long.parseLong((m.group(3) + "00").substring(0, 3));
                times.add((Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1000 + ms);
                end = m.end();
            }
            String text = row.substring(end).trim();
            if (!text.isEmpty()) for (long t : times) out.add(new Line(t, text));
        }
        out.sort((a, b) -> Long.compare(a.timeMs, b.timeMs));
        return out;
    }

    private static void keep(String[] plain, JSONObject json, String key) {
        if (plain[0].isEmpty()) plain[0] = string(json, key).trim();
    }

    /** org.json turns a JSON null into the word "null"; treat it as empty. */
    private static String string(JSONObject json, String key) {
        return json.isNull(key) ? "" : json.optString(key, "");
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(7000);
            c.setReadTimeout(12000);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "NanOS/0.4");
            if (c.getResponseCode() / 100 != 2) throw new IOException("HTTP " + c.getResponseCode());
            StringBuilder b = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) b.append(line).append('\n');
            }
            return b.toString();
        } finally {
            c.disconnect();
        }
    }
}
