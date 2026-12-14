package de.ggvalueinc.thru;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Holt den Katalog und einzelne Kartenpakete. Das ist die einzige Stelle in der
 * App, die überhaupt eine Verbindung öffnet — und sie tut es nur, wenn jemand
 * einen Download anstößt. Gesendet werden dabei nur die Anfrage nach der Datei,
 * keine Standorte, keine Kennungen, keine Nutzung.
 */
public class Fetcher {

    /** Wo die Pakete liegen. Leer = noch kein Server eingerichtet. */
    public static final String BASE = "http://http://localhost:8099/ (server configured outside the repository)/";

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

    /** Lädt ein Paket und legt es ab. */
    public static void download(final Context ctx, final String id, final Callback cb) {
        if (!configured()) { cb.done(null, "noserver"); return; }
        if ("running".equals(state)) { cb.done(null, "busy"); return; }
        state = "running"; got = 0; total = 0; error = null; current = id;
        Log.w("PACK", "download started: " + id);
        new Thread(new Runnable() {
            public void run() {
                String res = null, err = null;
                try {
                    String body = get(BASE + "packs/" + id + ".json", new Progress() {
                        public void onTotal(long t) { total = t; }
                        public void onChunk(long g) { got = g; }
                    });
                    String r = Packs.install(ctx, body);
                    if (!"ok".equals(r)) err = r; else res = r;
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                    Log.w("PACK", "download failed: " + e);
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

    private interface Progress {
        void onTotal(long t);
        void onChunk(long g);
    }

    private static String get(String url, Progress p) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Timeline/1.0");
        c.connect();
        int code = c.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        long len = c.getContentLength();
        if (p != null) p.onTotal(len);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream(len > 0 ? (int) len : 65536);
        byte[] buf = new byte[65536];
        int n;
        long sum = 0;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            sum += n;
            if (p != null) p.onChunk(sum);
        }
        in.close();
        c.disconnect();
        return out.toString("UTF-8");
    }
}
