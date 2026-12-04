/*
 * NovaLauncher home feeds: Minecraft news, Sodium/Iris update checks, saved servers.
 * Copied into ZalithLauncher/src/main/java/com/movtery/zalithlauncher/nova/ by
 * patches/apply_novalauncher.py. Licensed under GPL-3.0, like Zalith Launcher 2.
 *
 * Kept light on purpose:
 *  - Everything runs on one background thread; results are posted to the main thread.
 *  - Refreshes only happen while the Nova home is on screen (the home asks; nothing
 *    polls). The launcher activity is gone while the game runs, so nothing here runs then.
 *  - News is cached in SharedPreferences and re-fetched at most every 3 hours; update
 *    checks at most every 6 hours per version; servers.dat is re-read only when it changed.
 *
 * Sources (public, no key):
 *  - https://launchercontent.mojang.com/v2/news.json           (Minecraft launcher news)
 *  - https://launchercontent.mojang.com/v2/javaPatchNotes.json (Java Edition patch notes)
 *  - https://api.modrinth.com/v2/version_files/update          (latest version per file hash)
 */
package com.movtery.zalithlauncher.nova;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

final class NovaFeeds {
    private static final String TAG = "NovaFeeds";
    static final String NEWS_URL = "https://launchercontent.mojang.com/v2/news.json";
    static final String PATCH_NOTES_URL = "https://launchercontent.mojang.com/v2/javaPatchNotes.json";
    static final String MODRINTH_UPDATE_URL = "https://api.modrinth.com/v2/version_files/update";
    static final String NEWS_PAGE = "https://www.minecraft.net/en-us/articles";
    private static final String PREFS = "nova_launcher_prefs";
    private static final String KEY_NEWS = "feeds_news_v1";
    private static final String KEY_NEWS_AT = "feeds_news_at_v1";
    private static final long NEWS_TTL_MS = 3L * 60 * 60 * 1000;
    private static final long MODS_TTL_MS = 6L * 60 * 60 * 1000;

    interface Listener { void onChanged(); }

    static final class Item {
        final String kind, title, date, url;

        Item(String kind, String title, String date, String url) {
            this.kind = kind; this.title = title; this.date = date; this.url = url;
        }
    }

    static final class ModUpdate {
        final String name, installed, latest, url;
        final boolean upToDate;

        ModUpdate(String name, String installed, String latest, String url, boolean upToDate) {
            this.name = name; this.installed = installed; this.latest = latest; this.url = url; this.upToDate = upToDate;
        }
    }

    static final class Server {
        final String name, address;

        Server(String name, String address) { this.name = name; this.address = address; }
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NovaFeeds");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final List<Listener> listeners = new ArrayList<>();
    private static Context app;
    private static SharedPreferences prefs;
    private static String userAgent = "sniff-yt/NovaLauncher (github.com/sniff-yt/Windows)";

    private static List<Item> news = new ArrayList<>();
    private static boolean newsLoading = false;
    private static String newsError = null;

    private static String modsKey = null;
    private static long modsAt = 0L;
    private static boolean modsLoading = false;
    private static List<ModUpdate> mods = new ArrayList<>();
    private static String modsNote = null;

    private static String serversKey = null;
    private static List<Server> servers = new ArrayList<>();

    private NovaFeeds() {}

    static void init(Context c, String ua) {
        if (app != null) return;
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (ua != null) userAgent = ua;
        try {
            String cached = prefs.getString(KEY_NEWS, null);
            if (cached != null) news = parseCached(new JSONArray(cached));
        } catch (Throwable ignored) {}
    }

    static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }

    private static void changed() {
        for (Listener l : new ArrayList<>(listeners)) {
            try { l.onChanged(); } catch (Throwable t) { Log.w(TAG, "listener", t); }
        }
    }

    static List<Item> news() { return news; }
    static boolean newsLoading() { return newsLoading; }
    static String newsError() { return newsError; }
    static List<ModUpdate> mods() { return mods; }
    static boolean modsLoading() { return modsLoading; }
    static String modsNote() { return modsNote; }
    static List<Server> servers() { return servers; }

    /** The newest Java-relevant headline, for the announcement bar (null until loaded). */
    static Item headline() {
        for (Item i : news) if ("news".equals(i.kind)) return i;
        return news.isEmpty() ? null : news.get(0);
    }

    // ------------------------------------------------------------------
    // News + patch notes
    // ------------------------------------------------------------------
    static void refreshNews(boolean force) {
        if (app == null || newsLoading) return;
        long at = prefs.getLong(KEY_NEWS_AT, 0L);
        long now = System.currentTimeMillis();
        if (!force && !news.isEmpty() && now - at < NEWS_TTL_MS && now >= at) return;
        newsLoading = true;
        io.execute(() -> {
            List<Item> out = new ArrayList<>();
            String err = null;
            try {
                // Patch notes: the newest release and the newest snapshot / pre-release.
                JSONArray notes = new JSONObject(get(PATCH_NOTES_URL, 4 * 1024 * 1024)).optJSONArray("entries");
                Item release = null, snapshot = null;
                for (int i = 0; notes != null && i < notes.length() && (release == null || snapshot == null); i++) {
                    JSONObject e = notes.optJSONObject(i);
                    if (e == null) continue;
                    String type = e.optString("type", "");
                    String title = e.optString("title", "").trim();
                    String date = day(e.optString("date", ""));
                    if (title.isEmpty()) continue;
                    if (release == null && "release".equals(type)) release = new Item("release", title, date, null);
                    else if (snapshot == null && !"release".equals(type)) snapshot = new Item("snapshot", title, date, null);
                }
                // Launcher news, Java Edition only.
                JSONArray entries = new JSONObject(get(NEWS_URL, 2 * 1024 * 1024)).optJSONArray("entries");
                List<Item> java = new ArrayList<>();
                for (int i = 0; entries != null && i < entries.length() && java.size() < 3; i++) {
                    JSONObject e = entries.optJSONObject(i);
                    if (e == null) continue;
                    JSONArray types = e.optJSONArray("newsType");
                    boolean isJava = false;
                    for (int k = 0; types != null && k < types.length(); k++) {
                        if ("Java".equals(types.optString(k))) { isJava = true; break; }
                    }
                    if (!isJava) continue;
                    String link = e.optString("readMoreLink", "");
                    if (!link.startsWith("https://")) link = null;
                    String title = e.optString("title", "").trim();
                    if (!title.isEmpty()) java.add(new Item("news", title, day(e.optString("date", "")), link));
                }
                if (!java.isEmpty()) out.add(java.get(0));
                if (release != null) out.add(release);
                if (snapshot != null) out.add(snapshot);
                for (int i = 1; i < java.size(); i++) out.add(java.get(i));
            } catch (Throwable t) {
                Log.w(TAG, "news fetch failed", t);
                err = "Couldn't load the news. Check your connection.";
            }
            final String e = err;
            main.post(() -> {
                newsLoading = false;
                newsError = e;
                if (e == null && !out.isEmpty()) {
                    news = out;
                    prefs.edit().putString(KEY_NEWS, toCached(out).toString())
                            .putLong(KEY_NEWS_AT, System.currentTimeMillis()).apply();
                }
                changed();
            });
        });
    }

    private static String day(String iso) {
        return iso.length() >= 10 ? iso.substring(0, 10) : iso;
    }

    private static JSONArray toCached(List<Item> items) {
        JSONArray a = new JSONArray();
        for (Item i : items) {
            JSONObject o = new JSONObject();
            try {
                o.put("k", i.kind).put("t", i.title).put("d", i.date);
                if (i.url != null) o.put("u", i.url);
            } catch (Throwable ignored) {}
            a.put(o);
        }
        return a;
    }

    private static List<Item> parseCached(JSONArray a) {
        List<Item> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String u = o.optString("u", "");
            out.add(new Item(o.optString("k"), o.optString("t"), o.optString("d"), u.startsWith("https://") ? u : null));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Sodium / Iris update check (Modrinth, by file hash)
    // ------------------------------------------------------------------
    /**
     * @param modsDir  the version's mods folder
     * @param mc       Minecraft version ("26.3"), may be null
     * @param loader   Modrinth loader ("fabric", ...), may be null
     * @param prefixes file-name prefixes per project (slug -> prefixes)
     */
    static void checkMods(String versionKey, File modsDir, String mc, String loader,
                          Map<String, String[]> prefixes, boolean force) {
        if (app == null || modsLoading) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && versionKey.equals(modsKey) && modsAt != 0L && now - modsAt < MODS_TTL_MS) return;
        if (!versionKey.equals(modsKey)) {
            mods = new ArrayList<>();
            modsNote = null;
        }
        modsKey = versionKey;
        modsLoading = true;
        io.execute(() -> {
            List<ModUpdate> out = new ArrayList<>();
            String note = null;
            try {
                Map<String, String> hashToSlug = new HashMap<>();
                Map<String, String> hashToFile = new HashMap<>();
                String[] names = modsDir.list();
                if (names != null) {
                    for (String n : names) {
                        String ln = n.toLowerCase(Locale.ROOT);
                        if (!ln.endsWith(".jar")) continue;
                        for (Map.Entry<String, String[]> e : prefixes.entrySet()) {
                            boolean hit = false;
                            for (String p : e.getValue()) if (ln.startsWith(p)) { hit = true; break; }
                            if (!hit) continue;
                            String h = sha1(new File(modsDir, n));
                            if (h != null) { hashToSlug.put(h, e.getKey()); hashToFile.put(h, n); }
                            break;
                        }
                    }
                }
                if (hashToSlug.isEmpty()) {
                    note = "Sodium and Iris aren't installed in this version.";
                } else if (loader == null || mc == null) {
                    note = "This version has no mod loader, so updates can't be checked.";
                } else {
                    JSONObject body = new JSONObject();
                    JSONArray hs = new JSONArray();
                    for (String h : hashToSlug.keySet()) hs.put(h);
                    body.put("hashes", hs).put("algorithm", "sha1")
                            .put("loaders", new JSONArray().put(loader))
                            .put("game_versions", new JSONArray().put(mc));
                    JSONObject res = new JSONObject(post(MODRINTH_UPDATE_URL, body.toString()));
                    for (Map.Entry<String, String> e : hashToSlug.entrySet()) {
                        String slug = e.getValue();
                        String name = slug.substring(0, 1).toUpperCase(Locale.ROOT) + slug.substring(1);
                        String file = hashToFile.get(e.getKey());
                        JSONObject ver = res.optJSONObject(e.getKey());
                        if (ver == null) {
                            out.add(new ModUpdate(name, file, null, "https://modrinth.com/mod/" + slug, true));
                            continue;
                        }
                        boolean same = false;
                        JSONArray files = ver.optJSONArray("files");
                        for (int i = 0; files != null && i < files.length(); i++) {
                            JSONObject f = files.optJSONObject(i);
                            JSONObject hh = f != null ? f.optJSONObject("hashes") : null;
                            if (hh != null && e.getKey().equals(hh.optString("sha1"))) { same = true; break; }
                        }
                        out.add(new ModUpdate(name, file, ver.optString("version_number", "?"),
                                "https://modrinth.com/mod/" + slug, same));
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "mod update check failed", t);
                note = "Couldn't check Modrinth for updates.";
            }
            final String n = note;
            main.post(() -> {
                modsLoading = false;
                if (!versionKey.equals(modsKey)) return;
                mods = out;
                modsNote = n;
                modsAt = SystemClock.elapsedRealtime();
                changed();
            });
        });
    }

    // ------------------------------------------------------------------
    // Saved servers (servers.dat in the version's game folder)
    // ------------------------------------------------------------------
    static void loadServers(File gameDir) {
        if (app == null) return;
        final File f = new File(gameDir, "servers.dat");
        final String key = f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length();
        if (key.equals(serversKey)) return;
        serversKey = key;
        io.execute(() -> {
            List<Server> out = new ArrayList<>();
            try {
                if (f.isFile() && f.length() > 0 && f.length() < 4 * 1024 * 1024) out = readServers(f);
            } catch (Throwable t) {
                Log.w(TAG, "servers.dat unreadable", t);
            }
            final List<Server> list = out;
            main.post(() -> {
                if (!key.equals(serversKey)) return;
                servers = list;
                changed();
            });
        });
    }

    /** Minimal NBT reader: root compound -> "servers" list of compounds with name / ip / hidden. */
    static List<Server> readServers(File f) throws Exception {
        try (InputStream raw = new BufferedInputStream(new FileInputStream(f))) {
            raw.mark(2);
            int b0 = raw.read(), b1 = raw.read();
            raw.reset();
            InputStream in = (b0 == 0x1f && b1 == 0x8b) ? new GZIPInputStream(raw) : raw;
            DataInputStream d = new DataInputStream(in);
            if (d.readUnsignedByte() != 10) throw new java.io.IOException("not an NBT compound");
            d.readUTF();
            List<Server> out = new ArrayList<>();
            readCompound(d, out, 0, false);
            return out;
        }
    }

    private static void readCompound(DataInputStream d, List<Server> out, int depth, boolean isServer) throws Exception {
        if (depth > 16) throw new java.io.IOException("NBT too deep");
        String name = null, ip = null;
        boolean hidden = false;
        while (true) {
            int type = d.readUnsignedByte();
            if (type == 0) break;
            String key = d.readUTF();
            if (depth == 0 && type == 9 && "servers".equals(key)) {
                int elem = d.readUnsignedByte();
                int n = d.readInt();
                for (int i = 0; i < n; i++) {
                    if (elem == 10) readCompound(d, out, depth + 1, true);
                    else skip(d, elem, depth + 1);
                }
            } else if (isServer && type == 8 && ("name".equals(key) || "ip".equals(key))) {
                String v = d.readUTF();
                if ("name".equals(key)) name = v; else ip = v;
            } else if (isServer && type == 1 && "hidden".equals(key)) {
                hidden = d.readByte() != 0;
            } else {
                skip(d, type, depth + 1);
            }
        }
        if (isServer && ip != null && !ip.trim().isEmpty() && !hidden && out.size() < 50) {
            out.add(new Server(name != null && !name.trim().isEmpty() ? name.trim() : ip.trim(), ip.trim()));
        }
    }

    private static void skip(DataInputStream d, int type, int depth) throws Exception {
        if (depth > 32) throw new java.io.IOException("NBT too deep");
        switch (type) {
            case 1: d.skipBytes(1); break;
            case 2: d.skipBytes(2); break;
            case 3: case 5: d.skipBytes(4); break;
            case 4: case 6: d.skipBytes(8); break;
            case 7: skipN(d, d.readInt(), 1); break;
            case 8: d.skipBytes(d.readUnsignedShort()); break;
            case 9: {
                int elem = d.readUnsignedByte();
                int n = d.readInt();
                for (int i = 0; i < n; i++) skip(d, elem, depth + 1);
                break;
            }
            case 10:
                while (true) {
                    int t = d.readUnsignedByte();
                    if (t == 0) break;
                    d.skipBytes(d.readUnsignedShort());
                    skip(d, t, depth + 1);
                }
                break;
            case 11: skipN(d, d.readInt(), 4); break;
            case 12: skipN(d, d.readInt(), 8); break;
            default: throw new java.io.IOException("bad NBT tag " + type);
        }
    }

    private static void skipN(DataInputStream d, int n, int size) throws Exception {
        if (n < 0 || (long) n * size > 16L * 1024 * 1024) throw new java.io.IOException("NBT array too large");
        long left = (long) n * size;
        while (left > 0) {
            int s = d.skipBytes((int) Math.min(left, Integer.MAX_VALUE));
            if (s <= 0) throw new java.io.EOFException();
            left -= s;
        }
    }

    // ------------------------------------------------------------------
    // HTTP helpers
    // ------------------------------------------------------------------
    private static java.net.HttpURLConnection open(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(15_000);
        c.setRequestProperty("User-Agent", userAgent);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private static String read(java.net.HttpURLConnection c, int max) throws Exception {
        int code = c.getResponseCode();
        if (code != 200) throw new java.io.IOException("HTTP " + code);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
                if (bo.size() > max) throw new java.io.IOException("response too large");
            }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String get(String url, int max) throws Exception {
        java.net.HttpURLConnection c = open(url);
        try {
            return read(c, max);
        } finally {
            c.disconnect();
        }
    }

    private static String post(String url, String json) throws Exception {
        java.net.HttpURLConnection c = open(url);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream os = c.getOutputStream()) {
                os.write(body);
            }
            return read(c, 2 * 1024 * 1024);
        } finally {
            c.disconnect();
        }
    }

    private static String sha1(File f) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
