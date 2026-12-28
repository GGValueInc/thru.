package de.ggvalueinc.thru;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Journal index in its own database. Exports and the content provider only read
 * timeline.db, so neither can carry journal entries; the full backup takes both.
 */
class JournalDb extends SQLiteOpenHelper implements JournalImport.Index {

    JournalDb(Context ctx) {
        super(ctx, "journal.db", null, 3);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE journal_media (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " owner_type TEXT, owner_id TEXT, kind TEXT, path TEXT, created_at INTEGER,"
                + " anchor_ts INTEGER, anchor_lat REAL, anchor_lon REAL, text TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        // Notes keep their text in the row itself. The table is asked rather than oldV:
        // a database marked v2 without this column could otherwise never get it.
        if (!hasColumn(db, "text")) db.execSQL("ALTER TABLE journal_media ADD COLUMN text TEXT");
    }

    private static boolean hasColumn(SQLiteDatabase db, String name) {
        try (Cursor c = db.rawQuery("PRAGMA table_info(journal_media)", null)) {
            while (c.moveToNext()) {
                if (name.equals(c.getString(1))) return true;
            }
        }
        return false;
    }

    /** True when a row with this file path (or note text file) already exists. */
    public boolean hasPath(String path) {
        android.database.Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM journal_media WHERE path=?", new String[]{path});
        boolean found = c.moveToFirst();
        c.close();
        return found;
    }

    /** True when a note with this text and time already exists; for notes without a file. */
    boolean hasNote(long created, String text) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM journal_media WHERE kind='note' AND created_at=" + created
                        + " AND text=?", new String[]{text})) {
            return c.moveToFirst();
        }
    }

    public void add(JournalPaths.Media m) {
        ContentValues v = new ContentValues();
        v.put("owner_type", m.ownerType);
        v.put("owner_id", m.ownerId);
        v.put("kind", m.kind);
        v.put("path", m.path);
        v.put("created_at", m.created);
        v.put("anchor_ts", m.anchorTs);
        v.put("anchor_lat", m.lat);
        v.put("anchor_lon", m.lon);
        v.put("text", m.text);
        getWritableDatabase().insertOrThrow("journal_media", null, v);
    }

    public List<JournalPaths.Media> all() {
        List<JournalPaths.Media> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,owner_type,owner_id,kind,path,created_at,anchor_ts,anchor_lat,anchor_lon,text"
                        + " FROM journal_media ORDER BY created_at, id", null);
        while (c.moveToNext()) {
            JournalPaths.Media m = new JournalPaths.Media();
            m.id = c.getLong(0);
            m.ownerType = c.getString(1);
            m.ownerId = c.getString(2);
            m.kind = c.getString(3);
            m.path = c.getString(4);
            m.created = c.getLong(5);
            m.anchorTs = c.getLong(6);
            m.lat = c.getDouble(7);
            m.lon = c.getDouble(8);
            m.text = c.isNull(9) ? null : c.getString(9);
            out.add(m);
        }
        c.close();
        return out;
    }

    void delete(long id) {
        getWritableDatabase().delete("journal_media", "id=?", new String[]{String.valueOf(id)});
    }
}
