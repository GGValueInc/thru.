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

    private Log() { }

    public static synchronized void init(Context c) {
        if (file == null) file = new File(c.getFilesDir(), NAME);
    }

    public static synchronized void w(String tag, String msg) {
        if (file == null) return;
        try {
            if (file.length() > MAX_BYTES) rotate();
            FileOutputStream out = new FileOutputStream(file, true);
            String line = FMT.format(new Date()) + "  " + tag + "  " + msg + "\n";
            out.write(line.getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {
            // Protokoll darf die Aufzeichnung nie stören
        }
    }

    /** Behält beim Rotieren die jüngere Hälfte. */
    private static void rotate() {
        try {
            long keep = MAX_BYTES / 2;
            long len = file.length();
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
            FileOutputStream out = new FileOutputStream(file, false);
            out.write("[log rotated]\n".getBytes("UTF-8"));
            out.write(buf, 0, read);
            out.close();
        } catch (Exception ignored) { }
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
