package de.ggvalueinc.thru;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Kleines Protokoll im App-Speicher. Schreibt mit, was die Aufzeichnung tut,
 * damit sich ein verlorener Weg im Nachhinein erklären lässt.
 * Nichts davon verlässt das Gerät von selbst.
 */
public class Log {

    private static final String NAME = "timeline.log";
    private static final int MAX_BYTES = 262144;      // 256 KB, dann wird die ältere Hälfte verworfen
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private static File file;

    /** Zeitstempel fuer Dateinamen: 2026-12-17 20:45. */
    public static String stamp() {
        return FMT.format(new Date());
    }
    private static Context app;

    private Log() { }

    public static synchronized void init(Context c) {
        if (c == null) return;
        if (app == null) {
            Context a = null;
            try { a = c.getApplicationContext(); } catch (Exception ignored) { }
            app = a != null ? a : c;
        }
        if (file == null) file = new File(app.getFilesDir(), NAME);
    }

    public static synchronized void w(String tag, String msg) {
        String line;
        try {
            line = FMT.format(new Date()) + "  " + tag + "  " + msg + "\n";
        } catch (Exception e) {
            return;
        }
        if (file == null) {
            // Nicht mehr stumm: der Prozess hat noch keinen Log-Pfad. Passiert das in
            // einer Komponente, die vor App.onCreate() schreibt, steht es wenigstens
            // in logcat.
            android.util.Log.w("thru-log", tag + "  " + msg + " (log file not initialized)");
            return;
        }
        try {
            if (file.length() > MAX_BYTES) rotate();
            FileOutputStream out = new FileOutputStream(file, true);
            out.write(line.getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            android.util.Log.e("thru-log", "log write failed", e);
            rescue(line, e);
        }
    }

    /**
     * Letzter Versuch, wenn das Anhängen scheitert: Datei kürzen und die aktuelle
     * Zeile schreiben. Der alte Inhalt ist in dem Moment ohnehin nicht mehr
     * fortsetzbar; ohne diesen Versuch bliebe das Protokoll dauerhaft stumm.
     */
    private static void rescue(String line, Exception cause) {
        try {
            FileOutputStream out = new FileOutputStream(file, false);
            String note = FMT.format(new Date()) + "  LOG  reset after write failure: " + cause + "\n";
            out.write(note.getBytes("UTF-8"));
            out.write(line.getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            android.util.Log.e("thru-log", "log rescue failed", e);
        }
    }

    /** Behält beim Rotieren die jüngere Hälfte. */
    private static void rotate() {
        File tmp = null;
        try {
            long keep = MAX_BYTES / 2;
            long len = file.length();
            if (len <= keep) return;
            byte[] buf = new byte[(int) keep];
            FileInputStream in = new FileInputStream(file);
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
            byte[] marker = "[log rotated]\n".getBytes("UTF-8");

            // Erst in eine Nachbar-Datei schreiben und dann ersetzen. Scheitert das
            // Umbenennen, wird die Zieldatei direkt gekürzt; scheitert auch das,
            // bleibt die alte Datei wenigstens unangetastet.
            tmp = new File(file.getParentFile(), NAME + ".rotate");
            FileOutputStream out = new FileOutputStream(tmp, false);
            out.write(marker);
            out.write(buf, from, read - from);
            out.close();
            if (!tmp.renameTo(file)) {
                FileOutputStream direct = new FileOutputStream(file, false);
                direct.write(marker);
                direct.write(buf, from, read - from);
                direct.close();
                tmp.delete();
            }
        } catch (Exception e) {
            android.util.Log.e("thru-log", "log rotation failed", e);
            if (tmp != null) tmp.delete();
        }
    }

    /**
     * Alle Zeilen, die jünger sind als die angegebene Spanne.
     *
     * <p>Beim Melden eines Problems interessiert meist nur die letzte Stunde; die
     * Datei enthält aber bis zu 256 KB. Deshalb wird hier nach Zeitstempel gefiltert
     * statt nur nach Länge. Reicht die Datei nicht so weit zurück, kommt alles, was
     * vorhanden ist — eine ältere Grenze kann sie nicht herbeizaubern.</p>
     *
     * @param maxAgeMs Zeitfenster in Millisekunden, 0 für „alles"
     */
    public static synchronized String since(long maxAgeMs) {
        if (file == null || !file.exists()) return "";
        try {
            String all = readAll();
            if (maxAgeMs <= 0) return all;
            long from = System.currentTimeMillis() - maxAgeMs;
            StringBuilder out = new StringBuilder();
            for (String line : all.split("\n")) {
                if (line.length() < 19) { continue; }            // keine Zeitstempel-Zeile
                long ts;
                try {
                    ts = FMT.parse(line.substring(0, 19)).getTime();
                } catch (Exception e) {
                    continue;                                     // z. B. "[log rotated]"
                }
                if (ts >= from) {
                    if (out.length() == 0) {
                        out.append("— nur Zeilen der letzten ").append(span(maxAgeMs))
                           .append(" (ab ").append(FMT.format(new Date(from))).append(") —\n");
                    }
                    out.append(line).append('\n');
                }
            }
            if (out.length() == 0) {
                return "— keine Zeilen in den letzten " + span(maxAgeMs) + "; die Datei reicht "
                        + "nicht so weit zurück.\n";
            }
            return out.toString();
        } catch (Exception e) {
            return "log unreadable: " + e;
        }
    }

    /** Menschenlesbare Spanne für Kopfzeilen und Dateinamen. */
    public static String span(long ms) {
        if (ms <= 0) return "alles";
        long min = ms / 60000;
        if (min < 60) return min + " min";
        long h = min / 60;
        if (h < 48) return h + " h";
        return (h / 24) + " Tage";
    }

    private static String readAll() throws Exception {
        long len = file.length();
        byte[] buf = new byte[(int) len];
        FileInputStream in = new FileInputStream(file);
        int read = 0;
        while (read < buf.length) {
            int n = in.read(buf, read, buf.length - read);
            if (n <= 0) break;
            read += n;
        }
        in.close();
        return new String(buf, 0, read, "UTF-8");
    }

    /** Die letzten Bytes als Text, für den Versand über das Teilen-Menü. */
    public static synchronized String tail(int bytes) {
        if (file == null || !file.exists()) return "";
        try {
            long len = file.length();
            int want = (int) Math.min(bytes, len);
            byte[] buf = new byte[want];
            FileInputStream in = new FileInputStream(file);
            long skip = len - want, done = 0;
            while (done < skip) {
                long n = in.skip(skip - done);
                if (n <= 0) break;
                done += n;
            }
            int read = 0;
            while (read < want) {
                int n = in.read(buf, read, want - read);
                if (n <= 0) break;
                read += n;
            }
            in.close();
            return new String(buf, 0, read, "UTF-8");
        } catch (Exception e) {
            return "log unreadable: " + e;
        }
    }

    public static synchronized int size() {
        return file == null ? 0 : (int) file.length();
    }

    public static synchronized void clear() {
        if (file != null) { //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        w("LOG", "cleared");
    }
}
