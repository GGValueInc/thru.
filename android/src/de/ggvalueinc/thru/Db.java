package de.ggvalueinc.thru;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Lokale Ablage: eine Tabelle mit Rohpunkten, nichts verlässt das Gerät. */
public class Db extends SQLiteOpenHelper {

    private static final String NAME = "timeline.db";
    /**
     * 6: Tabelle stoplinks. Wird die Fassung nicht erhoeht, laeuft onUpgrade auf einem
     * bestehenden Geraet nie — dann fehlt die Tabelle und der Tagesaufbau scheitert mit
     * "no such table: stoplinks", also bleibt die Tagesliste leer.
     */
    private static final int VERSION = 8;

    public Db(Context ctx) {
        super(ctx, NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE points (" +
                "ts INTEGER PRIMARY KEY," +
                "lat REAL, lon REAL, acc REAL, spd REAL, cad INTEGER, mot REAL," +
                " gyr REAL, gfr REAL, gax REAL, afr REAL)");
        db.execSQL("CREATE INDEX idx_points_ts ON points(ts)");
        createFixes(db);
        createPlaces(db);
        createFavorites(db);
        createLegLinks(db);
        createLinkTables(db);
        createLabels(db);
    }

    /** Handkorrekturen: Zeitraum, gewünschte Art und die automatisch erkannte Art. */
    private static void createFixes(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS fixes (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "start INTEGER, end INTEGER, mode TEXT, auto TEXT)");
    }

    /** Eigene Namen für Orte: der Nutzer benennt einmal, die App merkt es sich. */
    private static void createPlaces(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS places (" +
                "lat REAL NOT NULL, lon REAL NOT NULL, name TEXT, ts INTEGER, " +
                "PRIMARY KEY(lat, lon))");
    }

    /** Lieblingsorte: benannter Punkt mit Radius, für Statistik und Verschleierung. */
    private static void createFavorites(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS favorites (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, lat REAL, lon REAL, radius INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) createFixes(db);
        if (oldV < 3) createPlaces(db);
        if (oldV < 4) createFavorites(db);
        if (oldV < 5) createLegLinks(db);
        if (oldV < 6) createLinkTables(db);
        if (oldV < 7) createLabels(db);
        if (oldV < 8) {
            // Messwerte fuer den Profilvergleich: Drehrate (Varianz, dominante Frequenz,
            // Achsenanteil) und die dominante Frequenz der Beschleunigung.
            db.execSQL("ALTER TABLE points ADD COLUMN gyr REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN gfr REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN gax REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN afr REAL");
        }
    }

    /** Von Hand verknüpfte Wege: je Paar die Startzeiten der beiden Stücke. */
    private static void createLegLinks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS leglinks (a INTEGER, b INTEGER, PRIMARY KEY(a,b))");
    }

    /**
     * Trainingsmarken: je Eintrag die Beurteilung des Nutzers. Nur fuer die Testphase —
     * die Tabelle sammelt, was der Algorithmus richtig oder falsch erkannt hat, damit
     * sich Schwellen und Regeln an echten Tagen nachjustieren lassen.
     */
    private static void createLabels(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS labels (" +
                "start INTEGER PRIMARY KEY, end INTEGER, kind TEXT, verdict TEXT," +
                " note TEXT, lat REAL, lon REAL, created INTEGER)");
    }

    /** Beurteilung ablegen oder überschreiben. */
    public void putLabel(long start, long end, String kind, String verdict, String note,
                         double lat, double lon) {
        ContentValues v = new ContentValues();
        v.put("start", start);
        v.put("end", end);
        v.put("kind", kind);
        v.put("verdict", verdict);
        v.put("note", note);
        v.put("lat", lat);
        v.put("lon", lon);
        v.put("created", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("labels", null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void delLabel(long start) {
        getWritableDatabase().delete("labels", "start=?", new String[]{String.valueOf(start)});
    }

    /** Alle Marken eines Zeitraums als JSON-ähnliche Zeilen. */
    public List<String[]> labels(long from, long to) {
        List<String[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT start,end,kind,verdict,note,lat,lon,created FROM labels"
                        + " WHERE start>=? AND start<? ORDER BY start", new String[]{
                String.valueOf(from), String.valueOf(to)});
        while (c.moveToNext()) {
            out.add(new String[]{String.valueOf(c.getLong(0)), String.valueOf(c.getLong(1)),
                    nz(c.getString(2)), nz(c.getString(3)), nz(c.getString(4)),
                    String.valueOf(c.getDouble(5)), String.valueOf(c.getDouble(6)),
                    String.valueOf(c.getLong(7))});
        }
        c.close();
        return out;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    /** Von Hand verknüpfte Aufenthalte: je Paar die Startzeiten der beiden Besuche. */
    private static void createLinkTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS stoplinks (a INTEGER, b INTEGER, PRIMARY KEY(a,b))");
    }

    // ---- Handkorrekturen ----------------------------------------------------

    /** Legt eine Korrektur für einen Zeitraum ab; die alte automatische Art wird mitgespeichert. */
    public void putFix(long start, long end, String mode, String auto) {
        ContentValues v = new ContentValues();
        v.put("start", start);
        v.put("end", end);
        v.put("mode", mode);
        v.put("auto", auto);
        getWritableDatabase().insert("fixes", null, v);
    }

    /** Löscht Korrekturen, die diesen Zeitraum berühren. */
    public void clearFix(long start, long end) {
        getWritableDatabase().delete("fixes", "start < ? AND end > ?",
                new String[]{String.valueOf(end), String.valueOf(start)});
    }

    /** Korrekturen eines Tages: je Eintrag {start, end, mode, auto}. */
    public List<String[]> fixes(long fromMs, long toMs) {
        List<String[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT start,end,mode,auto FROM fixes WHERE end >= ? AND start < ? ORDER BY id",
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)});
        while (c.moveToNext()) {
            out.add(new String[]{String.valueOf(c.getLong(0)), String.valueOf(c.getLong(1)),
                    c.getString(2), c.getString(3)});
        }
        c.close();
        return out;
    }

    public int fixCount() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM fixes", null);
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    public void insert(long ts, double lat, double lon, double acc, double spd, int cad, double mot) {
        insert(ts, lat, lon, acc, spd, cad, mot, 0, 0, 0, 0);
    }

    /** Wie oben, mit den Bewegungsmerkmalen (Drehrate und Frequenzen). */
    public void insert(long ts, double lat, double lon, double acc, double spd, int cad, double mot,
                       double gyr, double gfr, double gax, double afr) {
        ContentValues v = new ContentValues();
        v.put("ts", ts);
        v.put("lat", lat);
        v.put("lon", lon);
        v.put("acc", acc);
        v.put("spd", spd);
        v.put("cad", cad);
        v.put("mot", mot);
        v.put("gyr", gyr);
        v.put("gfr", gfr);
        v.put("gax", gax);
        v.put("afr", afr);
        getWritableDatabase().insertWithOnConflict("points", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Punkte zwischen zwei Zeitstempeln, aufsteigend. */
    public List<Seg.P> range(long fromMs, long toMs) {
        List<Seg.P> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT ts,lat,lon,acc,spd,cad,mot,gyr,gfr,gax,afr FROM points WHERE ts>=? AND ts<? ORDER BY ts",
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)});
        while (c.moveToNext()) {
            Seg.P p = new Seg.P();
            p.ts = c.getLong(0);
            p.lat = c.getDouble(1);
            p.lon = c.getDouble(2);
            p.acc = c.getDouble(3);
            p.spd = c.getDouble(4);
            p.cad = c.getInt(5);
            p.mot = c.getDouble(6);
            p.gyr = c.getDouble(7);
            p.gfr = c.getDouble(8);
            p.gax = c.getDouble(9);
            p.afr = c.getDouble(10);
            out.add(p);
        }
        c.close();
        return out;
    }

    /**
     * Erster je gespeicherter Punkt. Dient als Anker für Vorschläge: das Gebiet,
     * in dem die App zum ersten Mal geortet hat, gilt als Zuhause.
     */
    public Seg.P first() {
        return edge("ASC");
    }

    /** Neuester Punkt; Rückfall, solange der erste noch fehlt. */
    public Seg.P last() {
        return edge("DESC");
    }

    private Seg.P edge(String dir) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT ts,lat,lon,acc,spd,cad,mot FROM points ORDER BY ts " + dir + " LIMIT 1", null);
        Seg.P p = null;
        if (c.moveToFirst()) {
            p = new Seg.P();
            p.ts = c.getLong(0);
            p.lat = c.getDouble(1);
            p.lon = c.getDouble(2);
            p.acc = c.getDouble(3);
            p.spd = c.getDouble(4);
            p.cad = c.getInt(5);
            p.mot = c.getDouble(6);
        }
        c.close();
        return p;
    }

    // ---- Eigene Ortsnamen ---------------------------------------------------

    /** Rundet auf fünf Nachkommastellen, also gut einen Meter — der Schlüssel eines Ortes. */
    private static double key(double v) {
        return Math.round(v * 100000d) / 100000d;
    }

    /** Legt einen Namen ab; ein leerer Name löscht ihn wieder. */
    public void putPlace(double lat, double lon, String name) {
        double la = key(lat), lo = key(lon);
        if (name == null || name.trim().isEmpty()) {
            getWritableDatabase().delete("places", "lat=? AND lon=?",
                    new String[]{String.valueOf(la), String.valueOf(lo)});
            return;
        }
        ContentValues v = new ContentValues();
        v.put("lat", la);
        v.put("lon", lo);
        v.put("name", name.trim());
        v.put("ts", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("places", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Alle eigenen Namen als {lat, lon, name}. */
    public List<String[]> places() {
        List<String[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT lat,lon,name FROM places ORDER BY ts", null);
        while (c.moveToNext()) {
            out.add(new String[]{String.valueOf(c.getDouble(0)), String.valueOf(c.getDouble(1)), c.getString(2)});
        }
        c.close();
        return out;
    }

    public int count() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM points", null);
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    // ---- Lieblingsorte ------------------------------------------------------

    /** Legt einen Lieblingsort an und liefert seine Kennung. */
    public long putFavorite(String name, double lat, double lon, int radius) {
        ContentValues v = new ContentValues();
        v.put("name", name == null ? "" : name.trim());
        v.put("lat", lat);
        v.put("lon", lon);
        v.put("radius", Math.max(30, radius));
        return getWritableDatabase().insert("favorites", null, v);
    }

    /** Alle Lieblingsorte als {id, name, lat, lon, radius}. */
    public List<String[]> favorites() {
        List<String[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,name,lat,lon,radius FROM favorites ORDER BY name", null);
        while (c.moveToNext()) {
            out.add(new String[]{String.valueOf(c.getLong(0)), c.getString(1),
                    String.valueOf(c.getDouble(2)), String.valueOf(c.getDouble(3)),
                    String.valueOf(c.getInt(4))});
        }
        c.close();
        return out;
    }

    // ---- Verknüpfte Wege ----------------------------------------------------

    public void putLegLink(long a, long b) {
        long lo = Math.min(a, b), hi = Math.max(a, b);
        ContentValues v = new ContentValues();
        v.put("a", lo);
        v.put("b", hi);
        getWritableDatabase().insertWithOnConflict("leglinks", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void delLegLink(long a, long b) {
        long lo = Math.min(a, b), hi = Math.max(a, b);
        getWritableDatabase().delete("leglinks", "a=? AND b=?", new String[]{
                String.valueOf(lo), String.valueOf(hi)});
    }

    /** Zwei Aufenthalte als einen Besuch markieren. */
    public void putStopLink(long a, long b) {
        ContentValues v = new ContentValues();
        v.put("a", Math.min(a, b));
        v.put("b", Math.max(a, b));
        getWritableDatabase().insertWithOnConflict("stoplinks", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void delStopLink(long a, long b) {
        long lo = Math.min(a, b), hi = Math.max(a, b);
        getWritableDatabase().delete("stoplinks", "a=? AND b=?", new String[]{
                String.valueOf(lo), String.valueOf(hi)});
    }

    /** Alle Verknüpfungen zweier Aufenthalte. */
    public List<long[]> stopLinks() {
        List<long[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT a,b FROM stoplinks", null);
        while (c.moveToNext()) out.add(new long[]{c.getLong(0), c.getLong(1)});
        c.close();
        return out;
    }

    /** Alle Verknüpfungen als Paare von Startzeiten. */
    public List<long[]> legLinks() {
        List<long[]> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT a,b FROM leglinks", null);
        while (c.moveToNext()) out.add(new long[]{c.getLong(0), c.getLong(1)});
        c.close();
        return out;
    }

    /** Koordinaten eines Lieblingsorts, oder null wenn es ihn nicht gibt. */
    public double[] favoriteAt(long id) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT lat,lon FROM favorites WHERE id=?", new String[]{String.valueOf(id)});
        try {
            if (!c.moveToFirst()) return null;
            return new double[]{c.getDouble(0), c.getDouble(1)};
        } finally {
            c.close();
        }
    }

    public void delFavorite(long id) {
        getWritableDatabase().delete("favorites", "id=?", new String[]{String.valueOf(id)});
    }

    /** Tage mit Daten, neueste zuerst, als JJJJ-MM-TT in lokaler Zeit. */
    public List<String> days() {
        List<String> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT DISTINCT strftime('%Y-%m-%d', ts/1000, 'unixepoch', 'localtime') d " +
                        "FROM points ORDER BY d DESC", null);
        while (c.moveToNext()) out.add(c.getString(0));
        c.close();
        return out;
    }

    public void purge(int keepDays) {
        long cut = System.currentTimeMillis() - keepDays * 86400000L;
        getWritableDatabase().delete("points", "ts < ?", new String[]{String.valueOf(cut)});
    }

    public void clear() {
        getWritableDatabase().delete("points", null, null);
        getWritableDatabase().delete("fixes", null, null);
    }
}
