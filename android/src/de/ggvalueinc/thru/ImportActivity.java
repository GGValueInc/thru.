package de.ggvalueinc.thru;

import android.app.Activity;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * Import der Tagesexporte aus der alten Timeline-App (14.12.).
 *
 * Warum nicht über den Content-Provider: dessen Rohpunkt-Zugriff verlangt eine
 * Berechtigung, die die alte App selbst deklariert hat — die kann keine andere
 * App erhalten, auch nicht mit passendem Eintrag im Manifest (im Review als
 * F03/F04 bestätigt). Der Dateiweg über den Teilen-Dialog funktioniert dagegen
 * ohne Sonderrechte.
 *
 * Format (aus Export.json der alten App):
 *   {"date":"…","app":"Timeline","version":1,
 *    "points":[{"t":<ms>,"lat":…,"lon":…,"acc":…}],"segments":[…]}
 */
public class ImportActivity extends Activity {

    private static final int RC_PICK = 4711;
    /** An import outlives a screen rotation; a second one must not start next to it. */
    private static final java.util.concurrent.atomic.AtomicBoolean importing =
            new java.util.concurrent.atomic.AtomicBoolean();
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (28 * d);
        root.setPadding(p, p, p, p);
        root.setGravity(Gravity.START);

        TextView title = new TextView(this);
        title.setText("Import from Timeline");
        title.setTextSize(22);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF1E2A4B);
        root.addView(title);

        TextView note = new TextView(this);
        note.setText("Pick the JSON files the old Timeline app exported for each day. "
                + "Several files at once is fine; existing points are kept. "
                + "A full backup (thru-backup-\u2026.zip) brings back photos, audio and notes too.");
        note.setTextSize(13);
        note.setTextColor(0xFF5A6784);
        note.setPadding(0, (int) (8 * d), 0, (int) (18 * d));
        root.addView(note);

        Button pick = new Button(this);
        pick.setText("Pick export files");
        pick.setAllCaps(false);
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, RC_PICK);
        });
        root.addView(pick, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(0xFF5A6784);
        status.setPadding(0, (int) (16 * d), 0, 0);
        root.addView(status);

        setContentView(root);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != RC_PICK || res != RESULT_OK || data == null) return;

        java.util.List<Uri> uris = new java.util.ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (!importing.compareAndSet(false, true)) {
            status.setText("An import is still running.");
            return;
        }
        status.setText("Importing\u2026");
        // A backup with photos takes a while; the screen must stay responsive.
        new Thread(() -> {
            String msg;
            try {
                msg = importUris(uris);
            } catch (Exception e) {
                msg = "The import failed.";
                Log.w("IMPORT", "failed: " + e);
            } finally {
                importing.set(false);
            }
            final String text = msg;
            runOnUiThread(() -> status.setText(text));
        }, "import").start();
    }

    private String importUris(java.util.List<Uri> uris) {
        Db db = new Db(this);
        Set<Long> seen = new HashSet<>();
        int points = 0, files = 0, failed = 0, restored = 0, missing = 0;

        SQLiteDatabase sql = db.getWritableDatabase();
        // Full backups first and outside the transaction below: unpacking photos takes long,
        // and an open transaction would keep the running recording from storing points.
        java.util.List<Uri> single = new java.util.ArrayList<>();
        for (Uri u : uris) {
            try {
                if (!isZip(u)) { single.add(u); continue; }
                int[] n = restoreZip(sql, u);
                restored += n[0];
                missing += n[1];
                files++;
            } catch (Exception e) {
                failed++;
                Log.w("IMPORT", "backup failed: " + e);
            }
        }
        sql.beginTransaction();
        try {
            for (Uri u : single) {
                try {
                    byte[] data = readBytes(u);
                    if (data.length > 16 && new String(data, 0, 15, "UTF-8").equals("SQLite format 3")) {
                        // Vollbackup: die Tabellen der Sicherung übernehmen, statt sie zu ersetzen.
                        int n = restore(sql, data);
                        restored += n;
                        files++;
                        continue;
                    }
                    String text = new String(data, "UTF-8");
                    JSONObject o = new JSONObject(text);
                    JSONArray pts = o.optJSONArray("points");
                    if (pts == null) { failed++; continue; }
                    for (int i = 0; i < pts.length(); i++) {
                        JSONObject q = pts.getJSONObject(i);
                        long t = q.optLong("t", 0);
                        double lat = q.optDouble("lat", 0);
                        double lon = q.optDouble("lon", 0);
                        if (t <= 0 || (lat == 0 && lon == 0)) continue;
                        if (!seen.add(t)) continue;
                        ContentValuesHolder.insert(sql, t, lat, lon, q.optDouble("acc", 0));
                        points++;
                    }
                    files++;
                } catch (Exception e) {
                    failed++;
                    Log.w("IMPORT", "Datei fehlgeschlagen: " + e);
                }
            }
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
        Db.placesChanged();
        sql.close();
        db.close();

        String msg = files + " file(s) read, " + points + " points taken"
                + (restored > 0 ? ", " + restored + " from backup" : "")
                + (missing > 0 ? ", " + missing + " photos or recordings not in the backup" : "")
                + (failed > 0 ? ", " + failed + " failed" : "");
        Log.w("IMPORT", msg);
        return msg;
    }

    private boolean isZip(Uri u) throws Exception {
        try (InputStream in = open(u)) {
            byte[] head = new byte[5];
            int n = 0;
            for (int r; n < head.length && (r = in.read(head, n, head.length - n)) > 0; ) n += r;
            return NotesBackup.isZip(head);
        }
    }

    /**
     * Restores a full backup ZIP: points and places, then photos, audio and notes as files
     * under their old path and as rows of the journal database. A row is only added when it
     * is not there yet, so a second import adds nothing. Returns the number of restored
     * entries and of photo and audio rows skipped because their file is missing (backups
     * written before photos and audio were part of it).
     */
    private int[] restoreZip(SQLiteDatabase sql, Uri u) throws Exception {
        NotesBackup.Extracted x;
        try (InputStream in = open(u)) {
            x = NotesBackup.read(in, getCacheDir(), getFilesDir());
        }
        int n = 0, missing = 0;
        try {
            if (x.timeline == null || x.journal == null) {
                throw new java.io.IOException("not a full backup");
            }
            sql.beginTransaction();
            try {
                n += restore(sql, x.timeline);
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
            JournalDb jdb = new JournalDb(this);
            SQLiteDatabase src = SQLiteDatabase.openDatabase(x.journal.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY);
            try (android.database.Cursor c = src.rawQuery(
                    "SELECT owner_type,owner_id,kind,path,created_at,anchor_ts,anchor_lat,anchor_lon,text"
                            + " FROM journal_media ORDER BY id", null)) {
                while (c.moveToNext()) {
                    JournalPaths.Media m = new JournalPaths.Media();
                    m.ownerType = c.getString(0);
                    m.ownerId = c.getString(1);
                    m.kind = c.getString(2);
                    m.path = c.getString(3);
                    m.created = c.getLong(4);
                    m.anchorTs = c.getLong(5);
                    m.lat = c.getDouble(6);
                    m.lon = c.getDouble(7);
                    m.text = c.isNull(8) ? null : c.getString(8);
                    boolean note = JournalPaths.NOTE.equals(m.kind);
                    if (m.path == null) {
                        // A note may live in its row alone.
                        if (!note || m.text == null || jdb.hasNote(m.created, m.text)) continue;
                    } else {
                        // The path is later used to open and delete the file.
                        if (!m.path.matches(NotesBackup.FILE_PATTERN) || jdb.hasPath(m.path)) continue;
                        if (!note && !new java.io.File(getFilesDir(), m.path).isFile()) {
                            missing++;
                            continue;
                        }
                    }
                    jdb.add(m);
                    n++;
                }
            } finally {
                src.close();
                jdb.close();
            }
        } finally {
            if (x.timeline != null) x.timeline.delete();
            if (x.journal != null) x.journal.delete();
        }
        return new int[]{n, missing};
    }

    private int restore(SQLiteDatabase sql, byte[] data) throws Exception {
        java.io.File tmp = new java.io.File(getCacheDir(), "restore-incoming.db");
        java.io.FileOutputStream out = new java.io.FileOutputStream(tmp, false);
        try { out.write(data); out.getFD().sync(); } finally { out.close(); }
        try {
            return restore(sql, tmp);
        } finally {
            tmp.delete();
        }
    }

    /**
     * Liest die Tabellen einer Sicherung und hängt sie an die laufende Datenbank an.
     * Vorhandene Punkte bleiben unangetastet: die Sicherung darf live Aufgezeichnetes
     * nicht überschreiben (Review N4), deshalb INSERT OR IGNORE statt REPLACE.
     */
    private int restore(SQLiteDatabase sql, java.io.File file) throws Exception {
        SQLiteDatabase src = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY);
        int n = 0;
        try {
            android.database.Cursor c = src.rawQuery(
                    "SELECT ts,lat,lon,acc,spd,cad,mot FROM points", null);
            while (c.moveToNext()) {
                ContentValuesHolder.insert(sql, c.getLong(0), c.getDouble(1), c.getDouble(2),
                        c.getDouble(3), c.getDouble(4), c.getInt(5), c.getDouble(6));
                n++;
            }
            c.close();
            restorePlaces(sql, src);
            android.database.Cursor f = src.rawQuery("SELECT lat,lon,name FROM places", null);
            while (f.moveToNext()) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put("lat", f.getDouble(0));
                v.put("lon", f.getDouble(1));
                v.put("name", f.getString(2));
                sql.insertWithOnConflict("places", null, v, SQLiteDatabase.CONFLICT_IGNORE);
            }
            f.close();
        } finally {
            src.close();
        }
        return n;
    }

    /**
     * The places with name and radius, plus the marks of the old name table, so that a
     * name deleted before the backup does not return. Older backups may lack both tables.
     */
    private void restorePlaces(SQLiteDatabase sql, SQLiteDatabase src) {
        if (hasTable(src, "favorites")) {
            // Backups without the column restore as NULL and are classified on the next read.
            String source = Db.hasColumn(src, "favorites", "source") ? "source" : "NULL";
            android.database.Cursor c = src.rawQuery(
                    "SELECT name,lat,lon,radius," + source + " FROM favorites", null);
            while (c.moveToNext()) {
                Object[] row = {c.getString(0), c.getDouble(1), c.getDouble(2), c.getInt(3),
                        c.getString(4)};
                sql.execSQL("INSERT INTO favorites(name,lat,lon,radius,source) SELECT ?1,?2,?3,?4,?5 " +
                        "WHERE NOT EXISTS (SELECT 1 FROM favorites WHERE name IS ?1 " +
                        "AND abs(lat-?2)<0.0001 AND abs(lon-?3)<0.0001 " +
                        "AND (?5 IS NULL OR source IS ?5))", row);
            }
            c.close();
        }
        if (hasTable(src, "stay_names")) {
            // Names already on this device win; only entries from before the import count,
            // because the backup itself may hold overlapping ones.
            android.database.Cursor m = sql.rawQuery("SELECT IFNULL(MAX(id),0) FROM stay_names", null);
            long last = m.moveToFirst() ? m.getLong(0) : 0;
            m.close();
            android.database.Cursor c = src.rawQuery(
                    "SELECT start,end,lat,lon,name FROM stay_names ORDER BY id", null);
            while (c.moveToNext()) {
                sql.execSQL("INSERT INTO stay_names(start,end,lat,lon,name) SELECT ?1,?2,?3,?4,?5 " +
                        "WHERE NOT EXISTS (SELECT 1 FROM stay_names WHERE id<=?6 " +
                        "AND start<?2 AND end>?1)", new Object[]{c.getLong(0), c.getLong(1),
                        c.getDouble(2), c.getDouble(3), c.getString(4), last});
            }
            c.close();
        }
        if (hasTable(src, "places_taken")) {
            android.database.Cursor c = src.rawQuery("SELECT lat,lon FROM places_taken", null);
            while (c.moveToNext()) {
                sql.execSQL("INSERT OR IGNORE INTO places_taken(lat,lon) VALUES(?,?)",
                        new Object[]{c.getDouble(0), c.getDouble(1)});
            }
            c.close();
        }
    }

    private static boolean hasTable(SQLiteDatabase db, String name) {
        android.database.Cursor c = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{name});
        boolean found = c.moveToFirst();
        c.close();
        return found;
    }

    private InputStream open(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new IllegalStateException("kein InputStream");
        return in;
    }

    private byte[] readBytes(Uri u) throws Exception {
        InputStream in = open(u);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private String read(Uri u) throws Exception {
        return new String(readBytes(u), "UTF-8");
    }

    /** Kleiner Helfer, damit die Inserts in einer Transaktion laufen. */
    private static final class ContentValuesHolder {
        static void insert(SQLiteDatabase sql, long ts, double lat, double lon, double acc) {
            insert(sql, ts, lat, lon, acc, 0, 0, 0);
        }

        static void insert(SQLiteDatabase sql, long ts, double lat, double lon, double acc,
                           double spd, int cad, double mot) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("ts", ts);
            v.put("lat", lat);
            v.put("lon", lon);
            v.put("acc", acc);
            v.put("spd", spd);
            v.put("cad", cad);
            v.put("mot", mot);
            // Vorhandene Punkte werden nicht überschrieben: ein Import darf die live
            // aufgezeichneten Werte (Tempo, Schritte) nicht durch Nullen ersetzen.
            sql.insertWithOnConflict("points", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }
}
