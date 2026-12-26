package de.ggvalueinc.thru;

import android.content.ContentProvider;
import android.database.MatrixCursor;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Minimaler Datei-Aussteller fuer Log-Export, Tagesexporte, Zeitraum-Exporte und
 * das Vollbackup.
 *
 * Warum kein FileProvider: der Build bindet keine AndroidX-Core ein. Dieser Provider liefert nur Dateien aus dem Cache aus, deren
 * Namen dem Muster entsprechen, alles andere wird abgewiesen — kein
 * Pfad-Durchgriff moeglich.
 */
public class ShareFiles extends ContentProvider {

    public static final String AUTHORITY = "de.ggvalueinc.thru.share";
    static final String NAME = "timeline-log.txt";
    /** The only writable files: the camera puts a new journal photo here. */
    static final String CAPTURE_PREFIX = "capture-";

    /** Erlaubte Dateiendungen im Ausgabeordner; Pfadtrenner sind verboten. */
    private static boolean allowed(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.contains("/") || name.contains("\\") || name.contains("..")) return false;
        if (!name.matches("[A-Za-z0-9._-]+")) return false;
        return name.endsWith(".txt") || name.endsWith(".gpx") || name.endsWith(".json")
                || name.endsWith(".csv") || name.endsWith(".db") || name.endsWith(".zip");
    }

    /** URI fuer die zuletzt geschriebene Log-Datei. */
    public static Uri uri() {
        return uriFor(NAME);
    }

    /** URI fuer eine Datei im Cache, die dieser Provider ausliefern darf. */
    public static Uri uriFor(String name) {
        return Uri.parse("content://" + AUTHORITY + "/" + name);
    }

    public static String mime(String name) {
        if (name.endsWith(".jpg")) return "image/jpeg";
        if (name.endsWith(".gpx")) return "application/gpx+xml";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".csv")) return "text/csv";
        if (name.endsWith(".db")) return "application/octet-stream";
        if (name.endsWith(".zip")) return "application/zip";
        return "text/plain";
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name != null && name.matches(CAPTURE_PREFIX + "[0-9]+\\.jpg")) {
            // Not exported: only the camera app holding the one-time URI grant gets here.
            return ParcelFileDescriptor.open(new File(getContext().getCacheDir(), name),
                    ParcelFileDescriptor.parseMode(mode) | ParcelFileDescriptor.MODE_CREATE);
        }
        if (name == null || !allowed(name)) throw new FileNotFoundException("not allowed: " + uri);
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        File f = new File(getContext().getCacheDir(), name);
        if (!f.exists()) throw new FileNotFoundException("missing: " + name);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        return name == null ? "application/octet-stream" : mime(name);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        // Anzeigename und Groesse mitliefern, sonst zeigen manche Ziele nur die URI.
        String name = uri.getLastPathSegment();
        if (name == null || !allowed(name)) return null;
        java.io.File f = new java.io.File(getContext().getCacheDir(), name);
        MatrixCursor c = new MatrixCursor(new String[]{
                android.provider.OpenableColumns.DISPLAY_NAME,
                android.provider.OpenableColumns.SIZE});
        c.addRow(new Object[]{name, f.exists() ? f.length() : 0L});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        String name = uri.getLastPathSegment();
        if (name == null || !allowed(name)) return 0;
        return new File(getContext().getCacheDir(), name).delete() ? 1 : 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
