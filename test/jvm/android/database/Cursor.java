package android.database;

/** Test-Stub für die Cursor-Methoden der App. */
public interface Cursor {
    boolean moveToFirst();
    boolean moveToNext();
    int getInt(int column);
    String getString(int column);
    void close();
}