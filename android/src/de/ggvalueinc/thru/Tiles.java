package de.ggvalueinc.thru;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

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

    /**
     * Kantenlänge einer Kachel in Grad (ca. 2,2 km Nord-Süd). Bei 0,05 Grad war eine
     * Kachel 5,5 km breit; ein Tagesausschnitt von 2 km lag dann fast vollständig
     * innerhalb EINER Kachel, und die Karte zeigte nur den Bruchteil der Straßen, die
     * diese Kachel enthält. Feinere Kacheln kosten Platz in der Datenbank, bringen aber
     * genau die Straßen, die im Bild liegen.
     */
    static final double STEP = 0.02;

    /** Steigt, wenn sich das Kachelformat ändert — alte Indizes gelten dann als fehlend. */
    private static final int SCHEMA = 3;
    private static final String DB = "roads.db";

    private Tiles() { }

    static String tileOf(double lat, double lon) {
        int x = (int) Math.floor(lat / STEP);
        int y = (int) Math.floor(lon / STEP);
        return x + "_" + y;
    }

    private static SQLiteDatabase open(Context c) {
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(c.getDatabasePath(DB), null);
        // Lesen und Schreiben nacheinander: der Indexbau laeuft im Hintergrund, waehrend
        // die Karte im Vordergrund abfragt. Ohne WAL sperren sich beide gegenseitig.
        try { db.enableWriteAheadLogging(); } catch (Exception ignored) { }
        db.execSQL("CREATE TABLE IF NOT EXISTS roads (pack TEXT, tile TEXT, cls INTEGER, pts TEXT,"
                + " tx INTEGER, ty INTEGER)");
        try {
            db.execSQL("ALTER TABLE roads ADD COLUMN tx INTEGER");
            db.execSQL("ALTER TABLE roads ADD COLUMN ty INTEGER");
        } catch (Exception ignored) { }
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_roads ON roads(pack, tile)");
        // Für den Überblick über einen ganzen Tag wird nicht mehr je Kachel gefragt,
        // sondern über einen Zahlenbereich — dafür braucht es diesen Index.
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_roads_xy ON roads(pack, tx, ty, cls)");
        db.execSQL("CREATE TABLE IF NOT EXISTS packs (pack TEXT PRIMARY KEY, roads INTEGER, built INTEGER)");
        try {
            db.execSQL("ALTER TABLE packs ADD COLUMN schema INTEGER DEFAULT 0");
        } catch (Exception ignored) {
            // Spalte ist schon da — SQLite kennt kein "ADD COLUMN IF NOT EXISTS".
        }
        return db;
    }

    /** Merker je Paket: Die Oberfläche fragt den Status im Sekundentakt. */
    private static final java.util.HashMap<String, Boolean> READY = new java.util.HashMap<>();

    /** Ist der Kachelindex für dieses Paket vorhanden? */
    public static boolean ready(Context c, String id) {
        if (!PackIds.valid(id)) return false;
        synchronized (READY) {
            Boolean known = READY.get(id);
            if (known != null) return known;
        }
        SQLiteDatabase db = null;
        boolean ok = false;
        try {
            db = open(c);
            Cursor cur = db.rawQuery("SELECT roads, IFNULL(schema,0) FROM packs WHERE pack=?",
                    new String[]{id});
            ok = cur.moveToFirst() && cur.getInt(0) > 0 && cur.getInt(1) == SCHEMA;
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
    public static synchronized int build(Context c, String id, File src) {
        if (!PackIds.valid(id)) return -1;
        SQLiteDatabase db = null;
        try {
            db = open(c);
            db.beginTransaction();
            db.delete("roads", "pack=?", new String[]{id});
            db.delete("packs", "pack=?", new String[]{id});
            final String pack = id;
            final int[] seen = {0};
            // One prepared statement, reused for every row: no SQL is built from values.
            final SQLiteStatement insert = db.compileStatement(
                    "INSERT INTO roads(pack,tile,cls,pts,tx,ty) VALUES(?,?,?,?,?,?)");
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
                    // Die Straße muss in JEDER Kachel stehen, die ihre Bounding-Box
                    // berührt. Die frühere Kappung auf 3×3 ab der Südwestecke hat lange
                    // Straßen am anderen Ende ihres Verlaufs unsichtbar gemacht: die
                    // Abfrage fand dort keine Zeile mehr. Der Index wächst damit mit der
                    // echten Ausdehnung der Straßen statt mit einer stillen Abschneidung.
                    int tx0 = (int) Math.floor(minLat / STEP), tx1 = (int) Math.floor(maxLat / STEP);
                    int ty0 = (int) Math.floor(minLon / STEP), ty1 = (int) Math.floor(maxLon / STEP);
                    for (int tx = tx0; tx <= tx1; tx++) {
                        for (int ty = ty0; ty <= ty1; ty++) {
                            insert.bindString(1, pack);
                            insert.bindString(2, tx + "_" + ty);
                            insert.bindLong(3, cls);
                            insert.bindString(4, body);
                            insert.bindLong(5, tx);
                            insert.bindLong(6, ty);
                            insert.executeInsert();
                        }
                    }
                }
            });
            insert.close();
            db.execSQL("INSERT OR REPLACE INTO packs(pack,roads,built,schema) VALUES(?,?,?,?)",
                    new Object[]{id, count, System.currentTimeMillis(), SCHEMA});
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
     * Removes the roads of packages that are no longer installed and gives the space back.
     * Waits for a running {@link #build}, so call it in the background.
     *
     * @param installed gives the ids of the packages, asked after the wait
     */
    static synchronized void sweep(Context c, java.util.concurrent.Callable<java.util.List<String>> installed) {
        File f = c.getDatabasePath(DB);
        if (!f.exists()) return;
        SQLiteDatabase db = null;
        java.util.List<String> gone = new java.util.ArrayList<>();
        try {
            db = open(c);
            Cursor cur = db.rawQuery("SELECT pack FROM packs", null);
            while (cur.moveToNext()) gone.add(cur.getString(0));
            cur.close();
            gone.removeAll(installed.call());
            if (gone.isEmpty()) return;
            for (String id : gone) {
                db.beginTransaction();
                try {
                    db.delete("roads", "pack=?", new String[]{id});
                    db.delete("packs", "pack=?", new String[]{id});
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                forget(id);
            }
        } catch (Exception e) {
            Log.w("TILES", "sweep failed: " + e);
            gone.clear();
        } finally {
            if (db != null) db.close();
        }
        if (gone.isEmpty()) return;
        // Deleted rows leave the file as large as it was. Without room for the copy that
        // VACUUM makes it stays so, and the next package fills the space.
        long before = f.length();
        try {
            db = open(c);
            db.execSQL("VACUUM");
        } catch (Exception e) {
            Log.w("TILES", "vacuum failed: " + e);
        } finally {
            db.close();
        }
        Log.w("TILES", "roads of " + gone + " removed, " + (before - f.length()) / 1048576 + " MB freed");
    }

    /** Kurzbericht über den Index eines Pakets: Zeilen, Kacheln, Straßen laut Kopf. */
    public static String stats(Context c, String id) {
        if (!PackIds.valid(id)) return "invalid id";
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
     * Oberfläche stand, Android meldete „reagiert nicht" und beendete die App.
     *
     * <p>Wichtig ist aber auch, WELCHE Zeilen zurückkommen: ein schlichtes
     * {@code LIMIT 2000} auf dem Kachel-Index liefert die ersten 2000 Zeilen in
     * Indexreihenfolge. Die liegen bei lexikografisch sortierten Kachelschlüsseln alle
     * in einem schmalen Streifen am Südrand des Ausschnitts; die Karte zoomt danach auf
     * den Tagesweg, wo keine der gelieferten Straßen liegt. Deshalb wird je Kachel ein
     * Kontingent genommen und die Kacheln werden rundherum um den Mittelpunkt bedient.
     */
    public static String roads(Context c, String id, double lat0, double lon0,
                               double lat1, double lon1, int max) {
        return roads(c, java.util.Collections.singletonList(id), lat0, lon0, lat1, lon1, max, null);
    }

    /** Another package takes a tile over only with this many times the roads in it. */
    private static final double MUCH_MORE = 1.1;

    /**
     * The same for several packages, the preferred one first. Each tile is drawn from one
     * package only, or roads that two packages share would be drawn twice: the first package
     * that has the tile, unless another has clearly more roads there. That is the case at the
     * border of an area, where a package has only its own side.
     *
     * @param covered takes the tiles drawn, may be null
     */
    static String roads(Context c, java.util.List<String> ids, double lat0, double lon0,
                        double lat1, double lon1, int max, java.util.Set<String> covered) {
        for (String id : ids) if (!PackIds.valid(id)) return "[]";
        SQLiteDatabase db = null;
        StringBuilder sb = new StringBuilder(65536);
        int cap = Math.max(1, max);
        try {
            db = open(c);
            int tx0 = (int) Math.floor(lat0 / STEP), tx1 = (int) Math.floor(lat1 / STEP);
            int ty0 = (int) Math.floor(lon0 / STEP), ty1 = (int) Math.floor(lon1 / STEP);
            // Bei einem ganzen Tag mit 150 km sind es schnell über 100.000 Kacheln. Dann
            // wird nicht mehr jede Kachel gefragt, sondern ein Gitter über die ganze
            // Fläche gelegt: gleichmäßig verteilt statt nur in der Mitte. Vorher lagen
            // alle Kacheln in einem Fenster um den Mittelpunkt, und der Rest der Karte
            // blieb schwarz, obwohl die Route darüber lief.
            int txCount = tx1 - tx0 + 1, tyCount = ty1 - ty0 + 1;
            // Ein Tag mit 150 km umfasst über 100.000 Kacheln; eine Liste mit 100.000
            // Platzhaltern wäre absurd. Die Abfrage geht deshalb über den Zahlenbereich
            // (dafür gibt es idx_roads_xy). Bei großem Ausschnitt bleiben nur die
            // Hauptstraßen — sonst wäre das Bild bei dieser Fläche ein schwarzer Filz.
            boolean coarse = txCount * tyCount > 400;
            int tileCount = Math.max(1, Math.min(144, txCount * tyCount));
            // Ein Durchlauf über alle Zeilen des Fensters; je Kachel höchstens so viele
            // Kandidaten, dass die räumliche Streuung erhalten bleibt. Danach wird
            // reihum aus den Kacheln entnommen, Mittelpunkt zuerst.
            int perTile = Math.max(1, (cap + tileCount - 1) / tileCount);
            java.util.LinkedHashMap<String, java.util.List<String[]>> byTile =
                    new java.util.LinkedHashMap<>();
            java.util.Map<String, Integer> roadsIn = new java.util.HashMap<>();
            // Bei grossem Ausschnitt nur die Fernstrassen abfragen. Vorher wurde `coarse`
            // berechnet, aber nie verwendet: Der Index lieferte alle Klassen, und die
            // Obergrenze war mit Ortstrassen gefuellt, die beim weiten Zoom gar nicht
            // gezeichnet werden.
            for (String id : ids) {
                java.util.LinkedHashMap<String, java.util.List<String[]>> own = new java.util.LinkedHashMap<>();
                java.util.Map<String, Integer> count = new java.util.HashMap<>();
                Cursor cur = db.rawQuery(
                        "SELECT tile,cls,pts FROM roads WHERE pack=? AND tx BETWEEN ? AND ?"
                                + " AND ty BETWEEN ? AND ?"
                                + (coarse ? " AND cls IN (0,1)" : ""),
                        new String[]{id, String.valueOf(tx0), String.valueOf(tx1),
                                String.valueOf(ty0), String.valueOf(ty1)});
                while (cur.moveToNext()) {
                    String tile = cur.getString(0);
                    java.util.List<String[]> rows = own.get(tile);
                    if (rows == null) {
                        rows = new java.util.ArrayList<>();
                        own.put(tile, rows);
                    }
                    Integer n = count.get(tile);
                    count.put(tile, n == null ? 1 : n + 1);
                    if (rows.size() < perTile) {
                        rows.add(new String[]{String.valueOf(cur.getInt(1)), cur.getString(2)});
                    }
                }
                cur.close();
                for (String tile : own.keySet()) {
                    Integer before = roadsIn.get(tile);
                    if (before != null && count.get(tile) <= before * MUCH_MORE) continue;
                    byTile.put(tile, own.get(tile));
                    roadsIn.put(tile, count.get(tile));
                }
            }
            if (covered != null) covered.addAll(byTile.keySet());

            java.util.List<String> present = new java.util.ArrayList<>(byTile.keySet());
            final int fcx = (int) Math.floor(((lat0 + lat1) / 2) / STEP);
            final int fcy = (int) Math.floor(((lon0 + lon1) / 2) / STEP);
            java.util.Collections.sort(present, new java.util.Comparator<String>() {
                public int compare(String a, String b) {
                    int da = dist2(a, fcx, fcy), db2 = dist2(b, fcx, fcy);
                    if (da != db2) return da - db2;
                    return a.compareTo(b);
                }
            });

            sb.append('[');
            boolean first = true;
            int got = 0;
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            int[] pos = new int[present.size()];
            boolean progress = true;
            while (got < cap && progress) {
                progress = false;
                for (int i = 0; i < present.size() && got < cap; i++) {
                    java.util.List<String[]> rows = byTile.get(present.get(i));
                    int p = pos[i];
                    while (p < rows.size()) {
                        String[] row = rows.get(p++);
                        if (!seen.add(row[1])) continue;   // Straße liegt in mehreren Kacheln
                        if (!first) sb.append(',');
                        first = false;
                        sb.append('[').append(row[0]).append(",[");
                        String[] pts = row[1].split(";");
                        for (int j = 0; j < pts.length; j++) {
                            if (j > 0) sb.append(',');
                            sb.append('[').append(pts[j]).append(']');
                        }
                        sb.append("]]");
                        got++;
                        progress = true;
                        break;
                    }
                    pos[i] = p;
                }
            }
            sb.append(']');
            Log.w("TILES", "roads " + ids + ": " + got + " in tiles " + tx0 + ".." + tx1 + "/" + ty0 + ".." + ty1);
            return sb.toString();
        } catch (Exception e) {
            Log.w("TILES", "roads " + ids + " failed: " + e);
            return "[]";
        } finally {
            if (db != null) db.close();
        }
    }

    /** Quadratische Distanz eines Kachelschlüssels zum Mittelpunkt, für die Reihenfolge. */
    private static int dist2(String key, int cx, int cy) {
        int us = key.indexOf('_');
        int x = Integer.parseInt(key.substring(0, us));
        int y = Integer.parseInt(key.substring(us + 1));
        int dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy;
    }
}
