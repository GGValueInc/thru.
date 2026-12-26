package android.database.sqlite;

/** JVM stand-in for the prepared road insert of Tiles. */
public class SQLiteStatement {

    private final SQLiteDatabase db;
    private final Object[] args = new Object[6];

    SQLiteStatement(SQLiteDatabase db) { this.db = db; }

    public void bindString(int index, String value) { args[index - 1] = value; }

    public void bindLong(int index, long value) { args[index - 1] = value; }

    public long executeInsert() {
        return db.insertRoad((String) args[0], (String) args[1],
                ((Number) args[2]).intValue(), (String) args[3],
                ((Number) args[4]).longValue(), ((Number) args[5]).longValue());
    }

    public void close() { }
}
