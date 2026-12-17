package de.ggvalueinc.thru;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.Locale;

/**
 * Straßennetz eines Kartenpakets als Kacheln in einer Datenbank.
 *
 * <p>Warum: Ein Bundesland-Paket hat 250 MB. Es als Text in den Speicher zu holen
 * erzeugt drei Kopien gleichzeitig (Bytes, Java-Text, JS-Text) und beendet die App.
 * Deshalb wird das Paket beim Download einmal streamend gelesen (siehe
 * {@link RoadParser}) und die Straßen landen in einer Tabelle, aus der die Karte nur
 * die Kacheln des sichtbaren Ausschnitts abfragt. Der Speicherbedarf hängt dann an der
 * Bildschirmgröße, nicht an der Paketgröße.</p>
 */
public final class Tiles {

    /** Kantenlänge einer Kachel in Grad (ca. 5,5 km Nord-Süd). */
    static final double STEP = 0.05;
    private static final String DB = "roads.db";

    private Tiles() { }

    static String tileOf(double lat, double lon) {
        int x = (int) Math.floor(lat / STEP);
        int y = (int) Math.floor(lon / STEP);
        return x + "_" + y;
    }

    private static SQLiteDatabase open(Context c) {
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(c.getDatabasePath(DB), null);
        db.execSQL("CREATE TABLE IF NOT EXISTS roads (pack TEXT, tile TEXT, cls INTEGER, pts TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_roads ON roads(pack, tile)");
        db.execSQL("CREATE TABLE IF NOT EXISTS packs (pack TEXT PRIMARY KEY, roads INTEGER, built INTEGER)");
        return db;
    }

    /** Merker je Paket: Die Oberfläche fragt den Status im Sekundentakt. */
    private static final java.util.HashMap<String, Boolean> READY = new java.util.HashMap<>();

    /** Ist der Kachelindex für dieses Paket vorhanden? */
    public static boolean ready(Context c, String id) {
        synchronized (READY) {
            Boolean known = READY.get(id);
            if (known != null) return known;
        }
        SQLiteDatabase db = null;
        boolean ok = false;
        try {
            db = open(c);
            Cursor cur = db.rawQuery("SELECT roads FROM packs WHERE pack=?", new String[]{id});
            ok = cur.moveToFirst() && cur.getInt(0) > 0;
            cur.close();
        } catch (Exception e) {
            ok = false;
        } finally {
            if (db != null) db.close();
        }
        synchronized (READY) { READY.put(id, ok); }
        return ok;
    }

    /** Status nach einem Neubau verwerfen. */
    static void forget(String id) {
        synchronized (READY) { READY.remove(id); }
    }

    /**
     * Baut den Kachelindex aus einer Paketdatei, streamend ohne das JSON zu halten.
     * Liefert die Zahl der übernommenen Straßen, -1 bei Fehler.
     */
    public static int build(Context c, String id, File src) {
        SQLiteDatabase db = null;
        try {
            db = open(c);
            db.beginTransaction();
            db.delete("roads", "pack=?", new String[]{id});
            db.delete("packs", "pack=?", new String[]{id});
            final SQLiteDatabase target = db;
            final String pack = id;
            final int[] seen = {0};
            final StringBuilder batch = new StringBuilder(1 << 16);
            final int[] pending = {0};
            int count = RoadParser.parse(src, new RoadParser.Sink() {
                public void road(int cls, double[] coords) {
                    // Fortschritt alle 20.000 Straßen: daran sieht man im Protokoll, wie
                    // weit der Index bei einem großen Paket gekommen ist.
                    if (++seen[0] % 20000 == 0) {
                        Runtime r = Runtime.getRuntime();
                        Log.w("TILES", pack + ": " + seen[0] + " roads, heap "
                                + (r.totalMemory() - r.freeMemory()) / 1048576 + "/" + r.maxMemory() / 1048576 + " MB");
                    }
                    StringBuilder pts = new StringBuilder(coords.length * 12);
                    double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
                    for (int i = 0; i < coords.length; i += 2) {
                        double lat = coords[i], lon = coords[i + 1];
                        if (pts.length() > 0) pts.append(';');
                        pts.append(String.format(Locale.US, "%.5f,%.5f", lat, lon));
                        if (lat < minLat) minLat = lat;
                        if (lat > maxLat) maxLat = lat;
                        if (lon < minLon) minLon = lon;
                        if (lon > maxLon) maxLon = lon;
                    }
                    String body = pts.toString();
                    // Die Straße in die Kacheln eintragen, die ihre Bounding-Box berührt —
                    // aber höchstens neun. Eine Autobahn über zwei Grad hätte sonst über
                    // tausend Zeilen erzeugt und den Index auf Gigabyte aufgebläht.
                    int tx0 = (int) Math.floor(minLat / STEP), tx1 = (int) Math.floor(maxLat / STEP);
                    int ty0 = (int) Math.floor(minLon / STEP), ty1 = (int) Math.floor(maxLon / STEP);
                    int nx = Math.min(tx1 - tx0, 2), ny = Math.min(ty1 - ty0, 2);
                    for (int ix = 0; ix <= nx; ix++) {
                        for (int iy = 0; iy <= ny; iy++) {
                            // Sammeln statt einzeln schreiben: bei einem Bundesland sind es
                            // Millionen Zeilen, und ein eigener SQL-Aufruf je Kachel hätte
                            // Stunden gebraucht (und die App vorher beendet).
                            batch.append(batch.length() > 0 ? "," : "")
                                 .append("('").append(pack).append("','")
                                 .append(tx0 + ix).append('_').append(ty0 + iy).append("',")
                                 .append(cls).append(",'").append(body).append("')");
                            if (++pending[0] >= 400) flush(target, batch, pending);
                        }
                    }
                }
            });
            flush(db, batch, pending);
            db.execSQL("INSERT OR REPLACE INTO packs(pack,roads,built) VALUES(?,?,?)",
                    new Object[]{id, count, System.currentTimeMillis()});
            db.setTransactionSuccessful();
            Runtime r = Runtime.getRuntime();
            forget(id);
            Log.w("TILES", id + ": " + count + " roads indexed, heap "
                    + (r.totalMemory() - r.freeMemory()) / 1048576 + "/" + r.maxMemory() / 1048576 + " MB");
            return count;
        } catch (Exception e) {
            Log.w("TILES", "build " + id + " failed: " + e);
            return -1;
        } finally {
            try {
                if (db != null) {
                    db.endTransaction();
                    db.close();
                }
            } catch (Exception ignored) { }
        }
    }

        /**
     * Schreibt die gesammelten Zeilen in einem Aufruf. Die Werte bestehen nur aus Zahlen,
     * Kachelschlüsseln und Koordinatentext, deshalb genügt das Zusammensetzen.
     */
    private static void flush(SQLiteDatabase db, StringBuilder batch, int[] pending) {
        if (pending[0] == 0) return;
        db.execSQL("INSERT INTO roads(pack,tile,cls,pts) VALUES " + batch);
        batch.setLength(0);
        pending[0] = 0;
    }

    /** Kurzbericht über den Index eines Pakets: Zeilen, Kacheln, Straßen laut Kopf. */
    public static String stats(Context c, String id) {
        SQLiteDatabase db = null;
        try {
            db = open(c);
            Cursor a = db.rawQuery("SELECT COUNT(*), COUNT(DISTINCT tile) FROM roads WHERE pack=?",
                    new String[]{id});
            int rows = 0, tiles = 0;
            if (a.moveToFirst()) { rows = a.getInt(0); tiles = a.getInt(1); }
            a.close();
            int roads = 0;
            Cursor b = db.rawQuery("SELECT roads FROM packs WHERE pack=?", new String[]{id});
            if (b.moveToFirst()) roads = b.getInt(0);
            b.close();
            return "rows=" + rows + " tiles=" + tiles + " roads=" + roads;
        } catch (Exception e) {
            return "stats failed: " + e;
        } finally {
            if (db != null) db.close();
        }
    }

    /**
     * Straßen im Rechteck als JSON im selben Format wie das Paket.
     *
     * <p>Alle Kacheln in EINER Abfrage: vorher lief pro Kachel eine eigene Abfrage, bei
     * einem Ausschnitt von 1,2 Grad waren das 576 Abfragen im JS-Bridge-Thread — die
     * Oberfläche stand, Android meldete „reagiert nicht" und beendete die App.</p>
     */
    public static String roads(Context c, String id, double lat0, double lon0,
                               double lat1, double lon1, int max) {
        SQLiteDatabase db = null;
        StringBuilder sb = new StringBuilder(65536);
        try {
            db = open(c);
            int tx0 = (int) Math.floor(lat0 / STEP), tx1 = (int) Math.floor(lat1 / STEP);
            int ty0 = (int) Math.floor(lon0 / STEP), ty1 = (int) Math.floor(lon1 / STEP);
            // Obergrenze gegen einen Ausschnitt, der die halbe Republik umfasst.
            tx1 = Math.min(tx1, tx0 + 11);
            ty1 = Math.min(ty1, ty0 + 11);
            StringBuilder in = new StringBuilder();
            for (int tx = tx0; tx <= tx1; tx++) {
                for (int ty = ty0; ty <= ty1; ty++) {
                    if (in.length() > 0) in.append(',');
                    in.append('?');
                }
            }
            String[] args = new String[1 + (tx1 - tx0 + 1) * (ty1 - ty0 + 1)];
            args[0] = id;
            int k = 1;
            for (int tx = tx0; tx <= tx1; tx++) {
                for (int ty = ty0; ty <= ty1; ty++) args[k++] = tx + "_" + ty;
            }
            sb.append('[');
            boolean first = true;
            int got = 0;
            Cursor cur = db.rawQuery(
                    "SELECT cls,pts FROM roads WHERE pack=? AND tile IN (" + in + ") LIMIT " + Math.max(50, max),
                    args);
            while (cur.moveToNext()) {
                if (!first) sb.append(',');
                first = false;
                sb.append('[').append(cur.getInt(0)).append(",[");
                String[] pts = cur.getString(1).split(";");
                for (int i = 0; i < pts.length; i++) {
                    if (i > 0) sb.append(',');
                    sb.append('[').append(pts[i]).append(']');
                }
                sb.append("]]");
                if (++got >= max) break;
            }
            cur.close();
            sb.append(']');
            Log.w("TILES", "roads " + id + ": " + got + " in tiles " + tx0 + ".." + tx1 + "/" + ty0 + ".." + ty1);
            return sb.toString();
        } catch (Exception e) {
            Log.w("TILES", "roads " + id + " failed: " + e);
            return "[]";
        } finally {
            if (db != null) db.close();
        }
    }
}
