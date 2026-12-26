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
                + "Several files at once is fine; existing points are kept.");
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
        importUris(uris);
    }

    private void importUris(java.util.List<Uri> uris) {
        Db db = new Db(this);
        Set<Long> seen = new HashSet<>();
        int points = 0, files = 0, failed = 0, restored = 0;

        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            for (Uri u : uris) {
                try {
                    byte[] data = readBytes(u);
                    if (NotesBackup.isZip(data)) {
                        // Full backup: timeline tables, journal notes and note files.
                        restored += restoreZip(sql, data);
                        files++;
                        continue;
                    }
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
                + (failed > 0 ? ", " + failed + " failed" : "");
        status.setText(msg);
        Log.w("IMPORT", msg);
    }

    /**
     * Liest die Tabellen einer Sicherung und hängt sie an die laufende Datenbank an.
     * Vorhandene Punkte bleiben unangetastet: die Sicherung darf live Aufgezeichnetes
     * nicht überschreiben (Review N4), deshalb INSERT OR IGNORE statt REPLACE.
     */
    /**
     * Restores a full backup ZIP. Notes come back as rows of the journal database and as
     * files. A row is only added when its path is not there yet, so a second import adds nothing.
     */
    private int restoreZip(SQLiteDatabase sql, byte[] data) throws Exception {
        NotesBackup.Extracted x = NotesBackup.read(data, getCacheDir(), getFilesDir());
        int n = 0;
        if (x.timeline != null) n += restore(sql, NotesBackup.bytes(x.timeline));
        if (x.journal != null) {
            JournalDb jdb = new JournalDb(this);
            SQLiteDatabase src = SQLiteDatabase.openDatabase(x.journal.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY);
            try {
                android.database.Cursor c = src.rawQuery(
                        "SELECT owner_type,owner_id,path,created_at,anchor_ts,anchor_lat,anchor_lon,text"
                                + " FROM journal_media WHERE kind='note'", null);
                while (c.moveToNext()) {
                    String path = c.getString(2);
                    if (path == null || jdb.hasPath(path)) continue;
                    JournalPaths.Media m = new JournalPaths.Media();
                    m.ownerType = c.getString(0);
                    m.ownerId = c.getString(1);
                    m.kind = JournalPaths.NOTE;
                    m.path = path;
                    m.created = c.getLong(3);
                    m.anchorTs = c.getLong(4);
                    m.lat = c.getDouble(5);
                    m.lon = c.getDouble(6);
                    m.text = c.isNull(7) ? null : c.getString(7);
                    jdb.add(m);
                    n++;
                }
                c.close();
            } finally {
                src.close();
                jdb.close();
            }
        }
        return n;
    }

    private int restore(SQLiteDatabase sql, byte[] data) throws Exception {
        java.io.File tmp = new java.io.File(getCacheDir(), "restore-incoming.db");
        java.io.FileOutputStream out = new java.io.FileOutputStream(tmp, false);
        try { out.write(data); out.getFD().sync(); } finally { out.close(); }
        SQLiteDatabase src = SQLiteDatabase.openDatabase(tmp.getAbsolutePath(), null,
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
        tmp.delete();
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

    private byte[] readBytes(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new IllegalStateException("kein InputStream");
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
