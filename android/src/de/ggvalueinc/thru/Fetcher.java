package de.ggvalueinc.thru;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Holt den Katalog und einzelne Kartenpakete. Das ist die einzige Stelle in der
 * App, die Pakete und Stationslisten lädt — und sie tut es nur, wenn jemand die
 * Gebietsliste öffnet, einen Download anstößt oder die Monatsprüfung der Fahrpläne
 * fällig ist ({@link #checkCatalog}). Gesendet werden dabei nur die Anfrage nach der Datei,
 * keine Standorte, keine Kennungen, keine Nutzung.
 *
 * <p>Pakete werden STREAMEND auf die Platte geschrieben. Ein Bundesland hat 250 MB;
 * als ein String im Speicher beendet das die App (Flo 17.12.: Absturz nach dem
 * Bayern-Download). Danach wird der Kachelindex gebaut, damit die Karte nur noch
 * kleine Ausschnitte liest.</p>
 */
public class Fetcher {

    /**
     * Wo die Pakete liegen. Im Quellstand steht nur der Platzhalter; die echte
     * Adresse setzt der Build ein, aus einer Datei AUSSERHALB des Repositorys
     * (packs_server.local -> assets/packs_server.txt). Ohne dieses Asset bleibt
     * der Platzhalter und die Paketliste meldet "nicht erreichbar" — so steht die
     * echte Adresse in keinem veröffentlichten Stand (Flo, 24.12.).
     * All files lie flat in one folder, as the assets of a GitHub release do; see
     * docs/Package_Release.md.
     */
    public static final String DEFAULT_BASE = "http://localhost:8099/";
    /** Aktive Adresse; App.onCreate lädt das Build-Asset einmalig über. */
    public static String BASE = DEFAULT_BASE;

    /** Einmal beim Prozessstart: Asset mit der echten Paketserver-Adresse lesen. */
    public static void loadServerFile(Context ctx) {
        try (InputStream in = ctx.getAssets().open("packs_server.txt")) {
            java.util.Scanner s = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A");
            String v = s.hasNext() ? s.next().trim() : "";
            if (v.startsWith("http://") || v.startsWith("https://")) BASE = v.endsWith("/") ? v : v + "/";
        } catch (Exception ignored) { }
    }

    public interface Callback {
        void done(String result, String error);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    // Zustand des laufenden Downloads, für die Fortschrittsanzeige
    public static volatile String state = "idle";   // idle | running | done | error
    public static volatile long got = 0, total = 0;
    public static volatile String error = null;
    public static volatile String current = null;

    private static String catalog = null;
    private static long catalogAt = 0;

    public static boolean configured() { return BASE != null && BASE.length() > 8; }

    /** Was zuletzt geladen wurde, "" wenn noch nichts da ist. */
    public static String catalogCache() { return catalog == null ? "" : catalog; }

    /** Katalog der verfügbaren Gebiete, einmal je Stunde neu. */
    public static void catalog(final Context ctx, final Callback cb) {
        if (!configured()) { cb.done(null, "noserver"); return; }
        if (catalog != null && System.currentTimeMillis() - catalogAt < 3600000L) {
            cb.done(catalog, null);
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                String body = null, err = null;
                try {
                    body = get(BASE + "catalog.json", null);
                    // A login page instead of the list must not stay in the cache for an hour.
                    new org.json.JSONObject(body).getJSONArray("packages");
                    catalog = body;
                    catalogAt = System.currentTimeMillis();
                    setChecked(ctx, catalogAt);
                } catch (Exception e) {
                    body = null;
                    err = e.getClass().getSimpleName();
                    Log.w("PACK", "catalog failed: " + e);
                }
                final String b = body, e2 = err;
                UI.post(new Runnable() { public void run() { cb.done(b, e2); } });
                if (err == null) {
                    syncStations(ctx.getApplicationContext(), body);
                    retirePacks(ctx.getApplicationContext(), body);
                }
            }
        }, "pack-cat").start();
    }

    /** The last check for new timetables, in the settings of the app. */
    private static final String CHECKED = "timetable_check";
    private static boolean checking = false;

    private static void setChecked(Context ctx, long at) {
        ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE).edit().putLong(CHECKED, at).apply();
    }

    /**
     * Looks for new timetables when {@link TimetableCheck} says so, unseen by the user: reads
     * the catalog and loads the station lists whose version changed. Opening the list of
     * areas counts as a check as well. Packages the catalog no longer has are deleted then.
     *
     * <p>An installed package that was not in the last catalog, as after the update from a
     * version without this, makes the check due at once, but no more than once an hour.</p>
     *
     * <p>Without a network ({@link #offline}) nothing was sent and the check stays due for the next start; the app needs no permission to look
     * at the network state. After any other failure the lists stay as they are until the
     * next interval.</p>
     */
    static void checkCatalog(Context context, final long now) {
        final Context ctx = context.getApplicationContext();
        if (!configured() || !(TimetableCheck.due(ctx.getSharedPreferences("timeline",
                Context.MODE_PRIVATE).getLong(CHECKED, 0), now)
                || Math.abs(now - triedAt) >= 3600000L && unlisted(ctx))) return;
        synchronized (Fetcher.class) {
            if (checking) return;
            checking = true;
        }
        new Thread(new Runnable() {
            public void run() {
                boolean reached = true;
                try {
                    String body = get(BASE + "catalog.json", null);
                    Log.w("PACK", "timetable check");
                    syncStations(ctx, body);
                    retirePacks(ctx, body);
                } catch (Exception e) {
                    reached = !offline(e);
                    if (reached) Log.w("PACK", "timetable check failed: " + e);
                } finally {
                    if (reached) { setChecked(ctx, now); triedAt = now; }
                    synchronized (Fetcher.class) { checking = false; }
                }
            }
        }, "pack-check").start();
    }

    /** Ids in the last catalog, in the settings of the app. */
    private static final String LISTED = "catalog_ids";
    private static volatile long triedAt = 0;

    /** Whether a package is installed that the last catalog did not have. */
    private static boolean unlisted(Context ctx) {
        java.util.Set<String> listed = ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE)
                .getStringSet(LISTED, java.util.Collections.<String>emptySet());
        return !listed.containsAll(Packs.ids(ctx));
    }

    /** Deletes packages missing in a catalog that has just been read; see {@link Catalog#ids}. */
    private static void retirePacks(Context ctx, String catalog) {
        java.util.Set<String> listed = Catalog.ids(catalog);
        if (listed == null) {
            Log.w("PACK", "catalog incomplete, no package retired");
            return;
        }
        ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE).edit().putStringSet(LISTED, listed).apply();
        Packs.retire(ctx, listed, "running".equals(state) ? current : null);
    }

    /** Lists of the release that were older than ours, not to be fetched again in this run. */
    private static final java.util.Set<String> refused = new java.util.HashSet<>();

    /** Flight mode or no network: no name resolution, or no route if the address is known. */
    static boolean offline(Exception e) {
        return e instanceof java.net.UnknownHostException || e instanceof java.net.NoRouteToHostException
                || String.valueOf(e.getMessage()).contains("ENETUNREACH");
    }

    /**
     * Brings the station lists of bundled areas and installed packages to the versions the
     * catalog names.
     * Runs whenever a catalog was read and after a package was installed; without a new
     * timetable it opens no connection. A list that does not match its version or is older
     * than the one in use is refused and the old one stays.
     */
    static synchronized void syncStations(Context ctx, String catalog) {
        if (catalog == null) return;
        boolean changed = false;
        try {
            java.util.Set<String> areas = new java.util.HashSet<>(Packs.bundledStations(ctx));
            areas.addAll(Packs.ids(ctx));
            org.json.JSONArray all = new org.json.JSONObject(catalog).getJSONArray("packages");
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONObject p = all.optJSONObject(i);
                org.json.JSONObject s = p == null ? null : p.optJSONObject("stations");
                String id = p == null ? "" : p.optString("id");
                String want = s == null ? "" : s.optString("version");
                if (want.isEmpty() || !PackIds.valid(id) || !areas.contains(id)) continue;
                File target = Packs.stationsFile(ctx, id);
                File tmp = new File(target.getPath() + ".part");
                try {
                    if (target.exists() && want.equals(Stations.version(new FileInputStream(target)))) continue;
                    InputStream used = Packs.stations(ctx, id);
                    if (used != null && want.equals(Stations.version(used))) continue;
                    if (refused.contains(id + want)) continue;
                    long n = getToFile(BASE + "pack-" + id + ".stations.txt", tmp, null);
                    if (!want.equals(Stations.version(new FileInputStream(tmp)))) throw new Exception("wrong version");
                    // Another version is not always a newer one: the app may be ahead of the release.
                    used = Packs.stations(ctx, id);
                    if (used != null && Stations.older(new FileInputStream(tmp), used)) {
                        tmp.delete();
                        refused.add(id + want);
                        Log.w("PACK", "stations of " + id + ": " + want + " is older than the list in use, not taken");
                        continue;
                    }
                    if (!tmp.renameTo(target)) throw new Exception("not stored");
                    changed = true;
                    Log.w("PACK", "stations of " + id + ": " + want + " (" + n / 1024 + " KB)");
                } catch (Exception e) {
                    tmp.delete();
                    Log.w("PACK", "stations of " + id + " failed: " + e);
                }
            }
        } catch (org.json.JSONException e) {
            Log.w("PACK", "stations skipped: " + e);
        }
        if (changed) Stations.reload();
    }

    /** Lädt ein Paket auf die Platte und baut daraus den Kachelindex. */
    public static void download(final Context ctx, final String id, final Callback cb) {
        if (!PackIds.valid(id)) {
            Log.w("PACK", "download refused: invalid package id");
            cb.done(null, "badid");
            return;
        }
        if (!configured()) { cb.done(null, "noserver"); return; }
        if ("running".equals(state)) { cb.done(null, "busy"); return; }
        state = "running"; got = 0; total = 0; error = null; current = id;
        Log.w("PACK", "download started: " + id);
        final Context appCtx = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                String res = null, err = null;
                final File tmp = new File(appCtx.getCacheDir(), "pack_" + id + "_dl.json");
                // Speicher alle zwei Sekunden mitschreiben: wenn die App während des
                // Downloads oder beim Indexbau stirbt, steht im Protokoll, wie weit der
                // Heap hochgelaufen ist. Genau diese Zeile fehlte bisher.
                final boolean[] running = {true};
                Thread mem = new Thread(new Runnable() {
                    public void run() {
                        while (running[0]) {
                            try {
                                Runtime r = Runtime.getRuntime();
                                long used = (r.totalMemory() - r.freeMemory()) / 1048576;
                                Log.w("MEM", used + "/" + r.maxMemory() / 1048576 + " MB, got "
                                        + (got / 1048576) + " MB");
                                Thread.sleep(2000);
                            } catch (Exception e) { return; }
                        }
                    }
                }, "pack-mem");
                mem.setDaemon(true);
                mem.start();
                try {
                    // Streamend auf die Platte: der Speicher sieht nur 64-KB-Häppchen.
                    long written = getToFile(BASE + "pack-" + id + ".json", tmp, new Progress() {
                        public void onTotal(long t) { total = t; }
                        public void onChunk(long g) { got = g; }
                    });
                    Log.w("PACK", "downloaded " + (written / 1048576) + " MB");
                    if (written < 1024) throw new Exception("download too small");
                    // Kopf prüfen: eine abgebrochene Datei darf nie als installiert gelten.
                    if (!looksLikeJson(tmp)) throw new Exception("download incomplete");
                    String r = Packs.install(ctx, tmp, id);
                    if (!"ok".equals(r)) {
                        err = r;
                    } else {
                        res = r;
                        syncStations(appCtx, catalog);
                        File stored = Packs.file(appCtx, id);
                        int n = Tiles.build(appCtx, id, stored);
                        Log.w("PACK", "tiles for " + id + ": " + n);
                    }
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                    Log.w("PACK", "download failed: " + e);
                } finally {
                    running[0] = false;
                    if (err != null) tmp.delete();
                }
                final String r2 = res, e2 = err;
                state = e2 == null ? "done" : "error";
                error = e2;
                Log.w("PACK", "download " + id + ": " + (e2 == null ? "ok" : e2));
                UI.post(new Runnable() { public void run() { cb.done(r2, e2); } });
            }
        }, "pack-dl").start();
    }

    public static String stateJson() {
        // Der Fehlertext kommt von einer Ausnahme und kann Anführungszeichen enthalten;
        // von Hand zusammengesetzt macht er den Fortschrittsbalken unlesbar.
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("state", state == null ? "" : state);
            o.put("got", got);
            o.put("total", total);
            o.put("error", error == null ? "" : error);
            o.put("id", current == null ? "" : current);
            return o.toString();
        } catch (org.json.JSONException e) {
            Log.w("PACK", "state json failed: " + e.getMessage());
            return "{\"state\":\"\",\"got\":0,\"total\":0,\"error\":\"\",\"id\":\"\"}";
        }
    }

    private static boolean looksLikeJson(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] head = new byte[16];
            int n = in.read(head);
            in.close();
            for (int i = 0; i < n; i++) {
                if (head[i] == '{' || head[i] == '[') return true;
                if (head[i] != ' ' && head[i] != '\n' && head[i] != '\r' && head[i] != '\t') return false;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private interface Progress {
        void onTotal(long t);
        void onChunk(long g);
    }

    /** Schreibt die Antwort in eine Datei und liefert die Zahl der Bytes. */
    private static long getToFile(String url, File target, Progress p) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "thru/1.0");
        c.connect();
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        long len = c.getContentLength();
        if (p != null) p.onTotal(len);
        InputStream in = c.getInputStream();
        FileOutputStream out = new FileOutputStream(target, false);
        byte[] buf = new byte[65536];
        int n;
        long sum = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sum += n;
                if (p != null) p.onChunk(sum);
            }
            out.getFD().sync();
        } finally {
            try { in.close(); } catch (Exception ignored) { }
            try { out.close(); } catch (Exception ignored) { }
            c.disconnect();
        }
        return sum;
    }

    private static String get(String url, Progress p) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "thru/1.0");
        c.connect();
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        long len = c.getContentLength();
        if (p != null) p.onTotal(len);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream(len > 0 && len < (1 << 20) ? (int) len : 65536);
        byte[] buf = new byte[65536];
        int n;
        long sum = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sum += n;
                if (p != null) p.onChunk(sum);
            }
        } finally {
            try { in.close(); } catch (Exception ignored) { }
            c.disconnect();
        }
        return out.toString("UTF-8");
    }
}
