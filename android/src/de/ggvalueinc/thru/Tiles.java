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

    /** Ist der Kachelindex für dieses Paket vorhanden? */
    public static boolean ready(Context c, String id) {
        SQLiteDatabase db = null;
        try {
            db = open(c);
            Cursor cur = db.rawQuery("SELECT roads FROM packs WHERE pack=?", new String[]{id});
            boolean ok = cur.moveToFirst() && cur.getInt(0) > 0;
            cur.close();
            return ok;
        } catch (Exception e) {
            return false;
        } finally {
            if (db != null) db.close();
        }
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
            int count = RoadParser.parse(src, new RoadParser.Sink() {
                public void road(int cls, double[] coords) {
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
                    // Die Straße in jede Kachel eintragen, die ihre Bounding-Box berührt —
                    // sonst verschwinden Straßen, die aus der Nachbarkachel hereinragen.
                    for (double la = Math.floor(minLat / STEP) * STEP; la <= maxLat; la += STEP) {
                        for (double lo = Math.floor(minLon / STEP) * STEP; lo <= maxLon; lo += STEP) {
                            target.execSQL("INSERT INTO roads(pack,tile,cls,pts) VALUES(?,?,?,?)",
                                    new Object[]{pack, tileOf(la + 1e-6, lo + 1e-6), cls, body});
                        }
                    }
                }
            });
            db.execSQL("INSERT OR REPLACE INTO packs(pack,roads,built) VALUES(?,?,?)",
                    new Object[]{id, count, System.currentTimeMillis()});
            db.setTransactionSuccessful();
            Log.w("TILES", id + ": " + count + " roads indexed");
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

    /** Straßen im Rechteck als JSON im selben Format wie das Paket. */
    public static String roads(Context c, String id, double lat0, double lon0,
                               double lat1, double lon1, int max) {
        SQLiteDatabase db = null;
        StringBuilder sb = new StringBuilder(65536);
        try {
            db = open(c);
            sb.append('[');
            boolean first = true;
            int got = 0;
            outer:
            for (double la = Math.floor(lat0 / STEP) * STEP; la <= lat1; la += STEP) {
                for (double lo = Math.floor(lon0 / STEP) * STEP; lo <= lon1; lo += STEP) {
                    Cursor cur = db.rawQuery("SELECT cls,pts FROM roads WHERE pack=? AND tile=?",
                            new String[]{id, tileOf(la + 1e-6, lo + 1e-6)});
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
                        if (++got >= max) { cur.close(); break outer; }
                    }
                    cur.close();
                }
            }
            sb.append(']');
            return sb.toString();
        } catch (Exception e) {
            Log.w("TILES", "roads " + id + " failed: " + e);
            return "[]";
        } finally {
            if (db != null) db.close();
        }
    }
}
