package de.ggvalueinc.thru;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Journal index in its own database. Backup, exports and the content provider
 * only read timeline.db, so none of them can carry journal entries.
 */
class JournalDb extends SQLiteOpenHelper implements JournalImport.Index {

    JournalDb(Context ctx) {
        super(ctx, "journal.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE journal_media (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + " owner_type TEXT, owner_id TEXT, kind TEXT, path TEXT, created_at INTEGER,"
                + " anchor_ts INTEGER, anchor_lat REAL, anchor_lon REAL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { }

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
        getWritableDatabase().insertOrThrow("journal_media", null, v);
    }

    public List<JournalPaths.Media> all() {
        List<JournalPaths.Media> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,owner_type,owner_id,kind,path,created_at,anchor_ts,anchor_lat,anchor_lon"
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
            out.add(m);
        }
        c.close();
        return out;
    }

    void delete(long id) {
        getWritableDatabase().delete("journal_media", "id=?", new String[]{String.valueOf(id)});
    }
}
