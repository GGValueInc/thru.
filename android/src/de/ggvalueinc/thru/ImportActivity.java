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
        int points = 0, files = 0, failed = 0;

        SQLiteDatabase sql = db.getWritableDatabase();
        sql.beginTransaction();
        try {
            for (Uri u : uris) {
                try {
                    String text = read(u);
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
        sql.close();
        db.close();

        String msg = files + " file(s) read, " + points + " points taken"
                + (failed > 0 ? ", " + failed + " failed" : "");
        status.setText(msg);
        Log.w("IMPORT", msg);
    }

    private String read(Uri u) throws Exception {
        InputStream in = getContentResolver().openInputStream(u);
        if (in == null) throw new IllegalStateException("kein InputStream");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    /** Kleiner Helfer, damit die Inserts in einer Transaktion laufen. */
    private static final class ContentValuesHolder {
        static void insert(SQLiteDatabase sql, long ts, double lat, double lon, double acc) {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("ts", ts);
            v.put("lat", lat);
            v.put("lon", lon);
            v.put("acc", acc);
            v.put("spd", 0);
            v.put("cad", 0);
            v.put("mot", 0);
            sql.insertWithOnConflict("points", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }
}
