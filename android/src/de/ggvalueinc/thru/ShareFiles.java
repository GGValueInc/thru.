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
 * Minimaler Datei-Aussteller fuer den Log-Export (14.12.).
 *
 * Warum kein FileProvider: der Build laeuft ohne Gradle, in libs/ liegt keine
 * AndroidX-Core. Dieser Provider liefert genau eine Datei aus dem Cache aus,
 * alles andere wird abgewiesen — kein Pfad-Durchgriff moeglich.
 */
public class ShareFiles extends ContentProvider {

    public static final String AUTHORITY = "de.ggvalueinc.thru.share";
    static final String NAME = "timeline-log.txt";

    /** URI fuer die zuletzt geschriebene Log-Datei. */
    public static Uri uri() {
        return Uri.parse("content://" + AUTHORITY + "/" + NAME);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!NAME.equals(uri.getLastPathSegment())) throw new FileNotFoundException("not allowed: " + uri);
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        File f = new File(getContext().getCacheDir(), NAME);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "text/plain";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        // Anzeigename und Groesse mitliefern, sonst zeigen manche Ziele nur die URI.
        if (!NAME.equals(uri.getLastPathSegment())) return null;
        java.io.File f = new java.io.File(getContext().getCacheDir(), NAME);
        MatrixCursor c = new MatrixCursor(new String[]{
                android.provider.OpenableColumns.DISPLAY_NAME,
                android.provider.OpenableColumns.SIZE});
        c.addRow(new Object[]{NAME, f.length()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
