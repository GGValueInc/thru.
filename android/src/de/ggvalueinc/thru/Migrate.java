package de.ggvalueinc.thru;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

/**
 * Einmalige Übernahme der Rohpunkte aus der alten Timeline-App (14.12.).
 *
 * Hintergrund: mit der neuen Paketkennung de.ggvalueinc.thru ist thru. für
 * Android eine andere App; der private Speicher der alten Version ist von hier
 * aus nicht lesbar. Die alte App stellt ihre Rohpunkte aber über ihren
 * Content-Provider bereit, und dafuer genuegt die dort vergebene Leseberechtigung.
 *
 * Kopiert werden nur die Punkte — Orte und Wege rechnet die App ohnehin aus
 * ihnen neu. Laeuft genau einmal, danach steht ein Merker in den Prefs.
 */
public class Migrate {

    private static final String PREFS = "thru";
    private static final String KEY = "migrated_from_timeline";
    private static final Uri OLD_SAMPLES = Uri.parse("content://de.flo.timeline.provider/samples");
    private static final int MAX_POINTS = 500000;

    public static void fromTimelineOnce(Context ctx, Db db) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean(KEY, false)) return;
        // Schon eigene Daten? Dann nichts ueberschreiben.
        if (db.count() > 0) {
            Log.w("MIGRATE", "eigene Punkte vorhanden (" + db.count() + "), keine Uebernahme");
            p.edit().putBoolean(KEY, true).apply();
            return;
        }
        int taken = 0;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(OLD_SAMPLES,
                    new String[]{"ts", "lat", "lon", "accuracy", "speed"}, null, null, "ts ASC");
            if (c == null) {
                Log.w("MIGRATE", "alter Provider liefert nichts (nicht installiert?)");
                return;                      // Merker nicht setzen: beim naechsten Start erneut
            }
            while (c.moveToNext() && taken < MAX_POINTS) {
                long ts = c.getLong(0);
                double lat = c.getDouble(1);
                double lon = c.getDouble(2);
                double acc = c.getDouble(3);
                double spd = c.getDouble(4);
                if (lat == 0 && lon == 0) continue;
                db.insert(ts, lat, lon, acc, spd, 0, 0);
                taken++;
            }
            p.edit().putBoolean(KEY, true).apply();
            Log.w("MIGRATE", "Uebernahme aus Timeline: " + taken + " Punkte");
        } catch (Exception e) {
            Log.w("MIGRATE", "Uebernahme abgebrochen: " + e);
        } finally {
            if (c != null) c.close();
        }
    }
}
