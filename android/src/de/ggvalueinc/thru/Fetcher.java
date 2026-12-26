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
 * App, die überhaupt eine Verbindung öffnet — und sie tut es nur, wenn jemand
 * einen Download anstößt. Gesendet werden dabei nur die Anfrage nach der Datei,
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
     * Heimnetzadresse in keinem veröffentlichten Stand (Flo, 24.12.).
     */
    public static final String DEFAULT_BASE = "http://localhost:8099/";
    /** Aktive Adresse; App.onCreate lädt das Build-Asset einmalig über. */
    public static String BASE = DEFAULT_BASE;

    /** Einmal beim Prozessstart: Asset mit der echten Paketserver-Adresse lesen. */
    public static void loadServerFile(Context ctx) {
        try (InputStream in = ctx.getAssets().open("packs_server.txt")) {
            java.util.Scanner s = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A");
            String v = s.hasNext() ? s.next().trim() : "";
            if (v.startsWith("http://") || v.startsWith("https://")) BASE = v;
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
                    catalog = body;
                    catalogAt = System.currentTimeMillis();
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                    Log.w("PACK", "catalog failed: " + e);
                }
                final String b = body, e2 = err;
                UI.post(new Runnable() { public void run() { cb.done(b, e2); } });
            }
        }, "pack-cat").start();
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
                    long written = getToFile(BASE + "packs/" + id + ".json", tmp, new Progress() {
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
