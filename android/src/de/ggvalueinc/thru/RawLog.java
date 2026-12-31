package de.ggvalueinc.thru;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Rohdatenprotokoll der Ortung, parallel zur Datenbank (Full-Stack-Erhebung).
 *
 * <p>Was hier landet: jeder verworfene Fix mit Grund (drops.csv) und jeder
 * gespeicherte Fix (fixes.csv) - jeweils mit allen Werten, die hinterher ueber
 * die Qualitaet der Erhebung entscheiden: Anbieter, Hoehe, Sensorwerte
 * (Kadenz, Bewegungsmass), Satellitenanzahl und Akkustand. Die Datenbank
 * speichert nur die angenommenen Punkte; wer bewerten will, ob der Filter zu
 * streng war, braucht gerade die verworfenen Punkte mit vollem Kontext.</p>
 *
 * <p>Wie Log haelt jede Datei nur die juengere Haelfte: Bei Ueberlauf faellt die
 * aeltere Haelfte weg - der Beginn einer Messung geht verloren, das Ende (die
 * Fahrt) bleibt immer erhalten. Beide Dateien laufen im Vollbackup mit
 * (NotesBackup).</p>
 */
public final class RawLog {

    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    /** Pro Datei: rotieren, wenn sie groesser wird; die juengere Haelfte bleibt. */
    static final long MAX_BYTES = 2 * 1024 * 1024;

    private static File fixes;
    private static File drops;
    private static boolean warned = false;

    private RawLog() {}

    public static synchronized void init(Context ctx) {
        if (fixes != null || drops != null) return;
        Context c = ctx.getApplicationContext();
        fixes = new File(c.getFilesDir(), "fixes.csv");
        drops = new File(c.getFilesDir(), "drops.csv");
    }

    /** Nur fuer Tests: Dateipfade von aussen setzen, ohne Android-Kontext. */
    static synchronized void pathsForTest(File fixesFile, File dropsFile) {
        fixes = fixesFile;
        drops = dropsFile;
    }

    /** Ein gespeicherter Fix: kind ist "store" oder "heartbeat". */
    public static synchronized void fix(long ts, double lat, double lon, double acc,
                                        double spd, String provider, double alt, String kind,
                                        int cad, double mot, int sat, int batt, boolean chg) {
        write(fixes, line(ts, lat, lon, acc, spd, provider, alt, kind, cad, mot, sat, batt, chg));
    }

    /** Ein verworfener Fix mit Grund-Kurzcode als reason. */
    public static synchronized void drop(long ts, double lat, double lon, double acc,
                                        double spd, String provider, double alt, String reason,
                                        int cad, double mot, int sat, int batt, boolean chg) {
        write(drops, line(ts, lat, lon, acc, spd, provider, alt, reason, cad, mot, sat, batt, chg));
    }

    private static String line(long ts, double lat, double lon, double acc, double spd,
                               String provider, double alt, String reason,
                               int cad, double mot, int sat, int batt, boolean chg) {
        return ts + "," + FMT.format(new Date(ts)) + ","
                + num(lat, 6) + "," + num(lon, 6) + "," + num(acc, 1) + "," + num(spd, 2)
                + "," + (provider == null ? "" : provider) + "," + num(alt, 1) + "," + reason
                + "," + cad + "," + num(mot, 3) + "," + (sat < 0 ? "" : String.valueOf(sat))
                + "," + (batt < 0 ? "" : String.valueOf(batt)) + "," + (chg ? 1 : 0);
    }

    /** NaN wird zum leeren Feld, damit fehlende Hoehe nicht wie 0 m Hoehe aussieht. */
    private static String num(double v, int decimals) {
        if (Double.isNaN(v)) return "";
        return String.format(Locale.US, "%." + decimals + "f", v);
    }

    private static String header() {
        return "ts_ms,time,lat,lon,acc_m,spd_ms,provider,alt_m,reason,cad,mot,sat,batt_pct,charging";
    }

    private static void write(File f, String line) {
        if (f == null) {
            // Vor init: nichts speichern, aber einmalig melden, sonst bleibt es stumm.
            if (!warned) {
                warned = true;
                android.util.Log.w("thru-rawlog", "raw log not initialized, fix/drop lost");
            }
            return;
        }
        try {
            if (f.length() > MAX_BYTES) rotate(f);
            boolean fresh = f.length() == 0;
            FileOutputStream out = new FileOutputStream(f, true);
            if (fresh) out.write((header() + "\n").getBytes("UTF-8"));
            out.write((line + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            android.util.Log.e("thru-rawlog", "raw log write failed", e);
        }
    }

    /** Behaelt beim Rotieren die juengere Haelfte, wie Log.rotate. */
    private static void rotate(File f) {
        File tmp = null;
        try {
            long keep = MAX_BYTES / 2;
            long len = f.length();
            if (len <= keep) return;
            byte[] buf = new byte[(int) keep];
            FileInputStream in = new FileInputStream(f);
            long skip = len - keep;
            long done = 0;
            while (done < skip) {
                long n = in.skip(skip - done);
                if (n <= 0) break;
                done += n;
            }
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n <= 0) break;
                read += n;
            }
            in.close();

            // Die erste Zeile kann mitten im Satz beginnen; sie wird verworfen.
            int from = 0;
            while (from < read && buf[from] != '\n') from++;
            if (from < read) from++;
            byte[] marker = "[raw log rotated]\n".getBytes("UTF-8");

            tmp = new File(f.getParentFile(), f.getName() + ".rotate");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(marker);
            out.write(buf, from, read - from);
            out.close();
            if (!tmp.renameTo(f)) {
                tmp.delete();
                new FileOutputStream(f, false).close();
            }
        } catch (Exception e) {
            android.util.Log.e("thru-rawlog", "raw log rotate failed", e);
            if (tmp != null) tmp.delete();
        }
    }
}
