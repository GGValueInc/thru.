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
    private static final int VERSION = 14;

    /** Counts writes of the user's own changes: names, corrections, links, places. */
    private static final java.util.concurrent.atomic.AtomicLong EDITS = new java.util.concurrent.atomic.AtomicLong();
    /** Counts changed step data. Both are shared by all instances, for the caches in Bridge. */
    private static final java.util.concurrent.atomic.AtomicLong HEALTH = new java.util.concurrent.atomic.AtomicLong();

    static long edits() { return EDITS.get(); }

    static long healthEdits() { return HEALTH.get(); }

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
        createPlacesTaken(db);
        createLegLinks(db);
        createLinkTables(db);
        createGapAttach(db);
        createLabels(db);
        createHealthDays(db);
        createHealthChunks(db);
        createStayNames(db);
    }

    /** Handkorrekturen: Zeitraum, gewünschte Art und die automatisch erkannte Art. */
    private static void createFixes(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS fixes (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "start INTEGER, end INTEGER, mode TEXT, auto TEXT)");
    }

    /** Old name table: no longer written; taken over once and still read as a fallback. */
    private static void createPlaces(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS places (" +
                "lat REAL NOT NULL, lon REAL NOT NULL, name TEXT, ts INTEGER, " +
                "PRIMARY KEY(lat, lon))");
    }

    /** Lieblingsorte: benannter Punkt mit Radius, für Statistik und Verschleierung. */
    private static void createFavorites(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS favorites (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, lat REAL, lon REAL, radius INTEGER," +
                " source TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) createFixes(db);
        if (oldV < 3) createPlaces(db);
        if (oldV < 4) createFavorites(db);
        if (oldV < 5) createLegLinks(db);
        if (oldV < 6) createLinkTables(db);
        if (oldV < 13) createGapAttach(db);
        if (oldV < 7) createLabels(db);
        if (oldV < 8) {
            // Messwerte fuer den Profilvergleich: Drehrate (Varianz, dominante Frequenz,
            // Achsenanteil) und die dominante Frequenz der Beschleunigung.
            db.execSQL("ALTER TABLE points ADD COLUMN gyr REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN gfr REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN gax REAL");
            db.execSQL("ALTER TABLE points ADD COLUMN afr REAL");
        }
        if (oldV < 9) createHealthDays(db);
        if (oldV < 10) createHealthChunks(db);
        if (oldV < 11) createPlacesTaken(db);
        if (oldV < 12) addFavoriteSource(db);
        if (oldV < 14) createStayNames(db);
    }

    /** Names of single stays, each bound to the time span of its row; '' = deleted by the user. */
    private static void createStayNames(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS stay_names (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, end INTEGER," +
                " lat REAL, lon REAL, name TEXT)");
    }

    /** Existing rows stay NULL until OwnPlaces.classify sorts them into manual and auto. */
    private static void addFavoriteSource(SQLiteDatabase db) {
        // A database older than version 4 has just created the table with the column.
        if (!hasColumn(db, "favorites", "source")) {
            db.execSQL("ALTER TABLE favorites ADD COLUMN source TEXT");
        }
    }

    static boolean hasColumn(SQLiteDatabase db, String table, String column) {
        Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
        boolean found = false;
        while (c.moveToNext()) found |= column.equals(c.getString(1));
        c.close();
        return found;
    }

    /** Rows of the old name table that have already been taken over. */
    private static void createPlacesTaken(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS places_taken (" +
                "lat REAL NOT NULL, lon REAL NOT NULL, PRIMARY KEY(lat, lon))");
    }

    /** Von Hand verknüpfte Wege: je Paar die Startzeiten der beiden Stücke. */
    private static void createLegLinks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS leglinks (a INTEGER, b INTEGER, PRIMARY KEY(a,b))");
    }

    /**
     * Tageswerte aus Health Connect, eine Zeile je Tag.
     *
     * <p>Warum eine eigene Tabelle: Die Werte wurden bisher bei jedem Aufbau live abgefragt,
     * und weil das asynchron passierte, zeigte ein Tag gelegentlich die Schritte eines
     * anderen (Log 22.12.: 8230, 8975, 6015 innerhalb von 32 Sekunden, danach 16460 fuer
     * einen Tag mit 7288). Hier liegen sie fest, ein Wert je Tag, nachtraeglich
     * nachziehbar und ohne Wettlauf.</p>
     *
     * <p>{@code day} ist die lokale Mitternacht in Millisekunden, damit der Tag auch an
     * der Zeitumstellung 23 oder 25 Stunden haben darf.</p>
     */
    private static void createHealthDays(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS health_days (" +
                "day INTEGER PRIMARY KEY," +
                " steps INTEGER," +
                " dist_m REAL," +
                " kcal REAL," +
                " hr_avg REAL," +
                " hr_min REAL," +
                " hr_max REAL," +
                " sleep_min INTEGER," +
                " synced_at INTEGER," +
                " source TEXT)");
    }

    /**
     * Die einzelnen Schritt-Records eines Tages (Start, Ende, Anzahl).
     *
     * <p>Ohne sie lässt sich nur die Tagessumme anzeigen; die Verteilung auf die Wege und
     * Aufenthalte braucht die Stücke selbst. Sie werden deshalb beim Abgleich mitgespeichert
     * — dann ist die Zuordnung zu den Movements auch nachträglich möglich, ohne erneut bei
     * Health Connect zu fragen (Flo, 23.12.).</p>
     */
    private static void createHealthChunks(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS health_chunks (" +
                "day INTEGER, start INTEGER, end INTEGER, count INTEGER, " +
                "PRIMARY KEY(day, start, end))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_chunks_day ON health_chunks(day)");
    }

    /** Records eines Tages ersetzen (der Tag wird komplett neu geschrieben). */
    public void putHealthChunks(long day, java.util.List<long[]> chunks) {
        java.util.List<long[]> before = healthChunks(day);
        SQLiteDatabase w = getWritableDatabase();
        w.beginTransaction();
        try {
            w.delete("health_chunks", "day=?", new String[]{String.valueOf(day)});
            for (long[] c : chunks) {
                ContentValues v = new ContentValues();
                v.put("day", day);
                v.put("start", c[0]);
                v.put("end", c[1]);
                v.put("count", c[2]);
                w.insertWithOnConflict("health_chunks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
        // Every sync writes the day again; only other numbers count as a change.
        if (!java.util.Arrays.deepEquals(before.toArray(), healthChunks(day).toArray())) HEALTH.incrementAndGet();
    }

    /** Records eines Tages als {start, end, count}. */
    public java.util.List<long[]> healthChunks(long day) {
        java.util.List<long[]> out = new java.util.ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT start,end,count FROM health_chunks WHERE day=? ORDER BY start",
                new String[]{String.valueOf(day)});
        while (c.moveToNext()) out.add(new long[]{c.getLong(0), c.getLong(1), c.getLong(2)});
        c.close();
        return out;
    }

    /** Einen Tageswert schreiben oder ersetzen. */
    public void putHealthDay(long day, long steps, double distM, double kcal,
                             double hrAvg, double hrMin, double hrMax, int sleepMin, String source) {
        double[] before = healthDay(day);
        ContentValues v = new ContentValues();
        v.put("day", day);
        if (steps >= 0) v.put("steps", steps);
        if (distM >= 0) v.put("dist_m", distM);
        if (kcal >= 0) v.put("kcal", kcal);
        if (hrAvg >= 0) v.put("hr_avg", hrAvg);
        if (hrMin >= 0) v.put("hr_min", hrMin);
        if (hrMax >= 0) v.put("hr_max", hrMax);
        if (sleepMin >= 0) v.put("sleep_min", sleepMin);
        v.put("synced_at", System.currentTimeMillis());
        if (source != null) v.put("source", source);
        getWritableDatabase().insertWithOnConflict("health_days", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
        // Vorhandene Zeile nur ergaenzen, nicht ueberschreiben: Ein zweiter Lauf mit
        // unvollstaendiger Antwort darf einen guten Wert nicht loeschen.
        StringBuilder set = new StringBuilder();
        java.util.List<String> args = new java.util.ArrayList<>();
        for (String k : new String[]{"steps", "dist_m", "kcal", "hr_avg", "hr_min", "hr_max", "sleep_min"}) {
            if (v.containsKey(k)) {
                if (set.length() > 0) set.append(',');
                set.append(k).append("=?");
                args.add(String.valueOf(v.get(k)));
            }
        }
        set.append(",synced_at=?,source=?");
        args.add(String.valueOf(System.currentTimeMillis()));
        args.add(source == null ? "" : source);
        args.add(String.valueOf(day));
        getWritableDatabase().execSQL("UPDATE health_days SET " + set + " WHERE day=?", args.toArray());
        if (!java.util.Arrays.equals(before, healthDay(day))) HEALTH.incrementAndGet();
    }

    /** Tageswert als Feld: {steps, dist_m, kcal, hr_avg, hr_min, hr_max, sleep_min}, sonst null. */
    public double[] healthDay(long day) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT steps,dist_m,kcal,hr_avg,hr_min,hr_max,sleep_min FROM health_days WHERE day=?",
                new String[]{String.valueOf(day)});
        double[] out = null;
        if (c.moveToNext()) {
            out = new double[7];
            for (int i = 0; i < 7; i++) out[i] = c.isNull(i) ? -1 : c.getDouble(i);
        }
        c.close();
        return out;
    }

    /** Alle Tage, fuer die es Messpunkte gibt — Grundlage fuer den nachtraeglichen Abgleich. */
    public java.util.List<Long> daysWithPoints() {
        java.util.List<Long> out = new java.util.ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT DISTINCT ts FROM points ORDER BY ts", null);
        Long lastDay = null;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        while (c.moveToNext()) {
            long ts = c.getLong(0);
            cal.setTimeInMillis(ts);
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
            cal.set(java.util.Calendar.MINUTE, 0);
            cal.set(java.util.Calendar.SECOND, 0);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            long d = cal.getTimeInMillis();
            if (lastDay == null || d != lastDay) {
                out.add(d);
                lastDay = d;
            }
        }
        c.close();
        return out;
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
        EDITS.incrementAndGet();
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
        EDITS.incrementAndGet();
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

    /** Lücken ohne GPS, die zu einem Aufenthalt gehören: Lückenstart -> Aufenthaltsstart. */
    private static void createGapAttach(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS gapattach (gap INTEGER PRIMARY KEY, stop INTEGER)");
    }

    public void putGapAttach(long gapStart, long stopStart) {
        EDITS.incrementAndGet();
        ContentValues v = new ContentValues();
        v.put("gap", gapStart);
        v.put("stop", stopStart);
        getWritableDatabase().insertWithOnConflict("gapattach", null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Alle Lücken-Zuordnungen: Lückenstart -> Aufenthaltsstart. */
    public java.util.Map<Long, Long> gapAttachments() {
        java.util.Map<Long, Long> out = new java.util.HashMap<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT gap,stop FROM gapattach", null);
        while (c.moveToNext()) out.put(c.getLong(0), c.getLong(1));
        c.close();
        return out;
    }

    // ---- Handkorrekturen ----------------------------------------------------

    /** Legt eine Korrektur für einen Zeitraum ab; die alte automatische Art wird mitgespeichert. */
    public void putFix(long start, long end, String mode, String auto) {
        EDITS.incrementAndGet();
        ContentValues v = new ContentValues();
        v.put("start", start);
        v.put("end", end);
        v.put("mode", mode);
        v.put("auto", auto);
        getWritableDatabase().insert("fixes", null, v);
    }

    /** Löscht Korrekturen, die diesen Zeitraum berühren. */
    public void clearFix(long start, long end) {
        EDITS.incrementAndGet();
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

    // ---- Eigene Orte --------------------------------------------------------

    private final OwnPlaces.Store placeStore = new OwnPlaces.Store() {
        @Override public List<OwnPlaces.Entry> entries() {
            return placeRows("SELECT id,name,lat,lon,radius,source FROM favorites");
        }

        @Override public void insert(String name, double lat, double lon, int radius) {
            putFavorite(name, lat, lon, radius, OwnPlaces.AUTO);
        }

        @Override public void setSource(long id, String source) {
            ContentValues v = new ContentValues();
            v.put("source", source);
            getWritableDatabase().update("favorites", v, "id=?", new String[]{String.valueOf(id)});
            // Runs once per old row, so the log shows how many left the list.
            Log.w("FAV", "classified id=" + id + " as " + source);
        }

        @Override public List<OwnPlaces.Entry> legacy() {
            return placeRows("SELECT 0,name,lat,lon,0,NULL FROM places ORDER BY ts DESC");
        }

        @Override public List<OwnPlaces.Entry> pendingLegacy() {
            return placeRows("SELECT 0,name,lat,lon,0,NULL FROM places p WHERE NOT EXISTS " +
                    "(SELECT 1 FROM places_taken t WHERE t.lat=p.lat AND t.lon=p.lon) " +
                    "ORDER BY ts DESC");
        }

        @Override public void markLegacy(OwnPlaces.Entry row) {
            ContentValues v = new ContentValues();
            v.put("lat", row.lat);
            v.put("lon", row.lon);
            getWritableDatabase().insertWithOnConflict("places_taken", null, v,
                    SQLiteDatabase.CONFLICT_IGNORE);
        }
    };

    private List<OwnPlaces.Entry> placeRows(String sql) {
        List<OwnPlaces.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(sql, null);
        while (c.moveToNext()) {
            out.add(new OwnPlaces.Entry(c.getLong(0), c.getString(1),
                    c.getDouble(2), c.getDouble(3), c.getInt(4), c.getString(5)));
        }
        c.close();
        return out;
    }

    /** Bumped when rows arrive from outside (import); 1 at process start. */
    private static volatile int placesGeneration = 1;
    private static volatile int migratedGeneration = 0;

    /** Call after writing to the place tables with plain SQL, so the next read migrates again. */
    static synchronized void placesChanged() {
        placesGeneration++;
        EDITS.incrementAndGet();
    }

    /**
     * Takes old names over, once per process and again after an import. In one
     * transaction, because UI and provider may read at once.
     */
    private void migratePlaces() {
        int generation = placesGeneration;
        if (migratedGeneration == generation) return;
        SQLiteDatabase w = getWritableDatabase();
        w.beginTransaction();
        try {
            OwnPlaces.migrate(placeStore);
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
        migratedGeneration = generation;
    }

    /** All places with name, coordinates and radius. */
    public List<OwnPlaces.Entry> ownPlaces() {
        migratePlaces();
        return placeStore.entries();
    }

    /** Rows of the old name table, the fallback for spots without an entry. */
    public List<OwnPlaces.Entry> oldPlaces() {
        return placeStore.legacy();
    }

    // ---- Names of single stays ----------------------------------------------

    private final StayNames.Store stayStore = new StayNames.Store() {
        @Override public List<StayNames.Entry> touching(long start, long end) {
            return stayRows("WHERE start<" + end + " AND end>" + start);
        }

        @Override public void insert(long start, long end, double lat, double lon, String name) {
            ContentValues v = new ContentValues();
            v.put("start", start);
            v.put("end", end);
            v.put("lat", lat);
            v.put("lon", lon);
            v.put("name", name);
            getWritableDatabase().insertOrThrow("stay_names", null, v);
        }

        @Override public void delete(long id) {
            getWritableDatabase().delete("stay_names", "id=?", new String[]{String.valueOf(id)});
        }
    };

    private List<StayNames.Entry> stayRows(String where) {
        List<StayNames.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,start,end,lat,lon,name FROM stay_names " + where + " ORDER BY id DESC", null);
        while (c.moveToNext()) {
            out.add(new StayNames.Entry(c.getLong(0), c.getLong(1), c.getLong(2),
                    c.getDouble(3), c.getDouble(4), c.getString(5)));
        }
        c.close();
        return out;
    }

    /** All names given to single stays, newest first. */
    public List<StayNames.Entry> stayNames() {
        return stayRows("");
    }

    /** Names of the stays that touch a span, newest first. */
    public List<StayNames.Entry> stayNames(long from, long to) {
        return stayStore.touching(from, to);
    }

    /** Names the one stay with this span; an empty name deletes its name. */
    public void nameStay(long start, long end, double lat, double lon, String name) {
        EDITS.incrementAndGet();
        SQLiteDatabase w = getWritableDatabase();
        w.beginTransaction();
        try {
            StayNames.set(stayStore, start, end, lat, lon, name);
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
    }

    /** Number of points between two timestamps, without loading them. */
    public int count(long fromMs, long toMs) {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM points WHERE ts>=? AND ts<?",
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)});
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    public int count() {
        Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM points", null);
        int n = c.moveToFirst() ? c.getInt(0) : 0;
        c.close();
        return n;
    }

    // ---- Lieblingsorte ------------------------------------------------------

    /** Stores a place and returns its id; source is OwnPlaces.MANUAL or AUTO. */
    public long putFavorite(String name, double lat, double lon, int radius, String source) {
        EDITS.incrementAndGet();
        ContentValues v = new ContentValues();
        v.put("name", name == null ? "" : name.trim());
        v.put("lat", lat);
        v.put("lon", lon);
        v.put("radius", Math.max(30, radius));
        v.put("source", source);
        return getWritableDatabase().insert("favorites", null, v);
    }

    /** The manually added places ("Places I care about") as {id, name, lat, lon, radius}. */
    public List<String[]> favorites() {
        List<OwnPlaces.Entry> mine = OwnPlaces.listed(ownPlaces());
        java.util.Collections.sort(mine, (a, b) -> a.name.compareTo(b.name));
        List<String[]> out = new ArrayList<>();
        for (OwnPlaces.Entry e : mine) {
            out.add(new String[]{String.valueOf(e.id), e.name, String.valueOf(e.lat),
                    String.valueOf(e.lon), String.valueOf(e.radius)});
        }
        return out;
    }

    // ---- Verknüpfte Wege ----------------------------------------------------

    public void putLegLink(long a, long b) {
        EDITS.incrementAndGet();
        long lo = Math.min(a, b), hi = Math.max(a, b);
        ContentValues v = new ContentValues();
        v.put("a", lo);
        v.put("b", hi);
        getWritableDatabase().insertWithOnConflict("leglinks", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void delLegLink(long a, long b) {
        EDITS.incrementAndGet();
        long lo = Math.min(a, b), hi = Math.max(a, b);
        getWritableDatabase().delete("leglinks", "a=? AND b=?", new String[]{
                String.valueOf(lo), String.valueOf(hi)});
    }

    /** Zwei Aufenthalte als einen Besuch markieren. */
    public void putStopLink(long a, long b) {
        EDITS.incrementAndGet();
        ContentValues v = new ContentValues();
        v.put("a", Math.min(a, b));
        v.put("b", Math.max(a, b));
        getWritableDatabase().insertWithOnConflict("stoplinks", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void delStopLink(long a, long b) {
        EDITS.incrementAndGet();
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

    public void delFavorite(long id) {
        EDITS.incrementAndGet();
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

    public void clear() {
        EDITS.incrementAndGet();
        getWritableDatabase().delete("points", null, null);
        getWritableDatabase().delete("fixes", null, null);
        getWritableDatabase().delete("stay_names", null, null);
    }
}
