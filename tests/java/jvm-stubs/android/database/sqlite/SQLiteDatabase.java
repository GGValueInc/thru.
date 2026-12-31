package android.database.sqlite;

import android.database.Cursor;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Winziger In-Memory-Ersatz für die SQLite-Aufrufe von Tiles, nur für JVM-Tests.
 *
 * <p>Nachgebildet werden Tabelleninhalt und die für den Fehler entscheidende
 * Indexreihenfolge: Der echte Index ist (pack,tile), also kommen Zeilen mit
 * LIMIT in lexikografischer Kachelreihenfolge zurück. Genau daran scheiterte die
 * Karte. Ein echtes SQLite wäre schöner, ist auf dem Host aber nicht vorhanden.
 */
public class SQLiteDatabase {

    private static final Map<String, Store> DBS = new HashMap<>();

    private static class Row {
        final String pack, tile, pts;
        final int cls, seq;
        long tx, ty;
        Row(String pack, String tile, int cls, String pts, int seq) {
            this.pack = pack; this.tile = tile; this.cls = cls; this.pts = pts; this.seq = seq;
        }
    }

    private static class Store {
        final List<Row> roads = new ArrayList<>();
        final Map<String, Integer> packs = new HashMap<>();
        final Map<String, Integer> schemas = new HashMap<>();
        int seq;
    }

    private final Store store;

    private SQLiteDatabase(Store store) { this.store = store; }

    public static SQLiteDatabase openOrCreateDatabase(File file, Object factory) {
        String key = file.getAbsolutePath();
        synchronized (DBS) {
            Store s = DBS.get(key);
            if (s == null) { s = new Store(); DBS.put(key, s); }
            return new SQLiteDatabase(s);
        }
    }

    public void beginTransaction() { }
    public void setTransactionSuccessful() { }
    public void endTransaction() { }
    public void close() { }

    public void execSQL(String sql) { execSQL(sql, null); }

    public void execSQL(String sql, Object[] args) {
        String s = sql.trim();
        String upper = s.toUpperCase(Locale.ROOT);
        if (upper.startsWith("CREATE TABLE") || upper.startsWith("CREATE INDEX")
                || upper.equals("VACUUM") || upper.startsWith("BEGIN") || upper.startsWith("COMMIT")) return;
        if (upper.startsWith("INSERT INTO ROADS")) {
            int at = upper.indexOf(" VALUES ");
            if (at < 0) return;
            for (List<String> v : parseValues(s.substring(at + 8))) {
                if (v.size() < 4) continue;
                store.roads.add(new Row(v.get(0), v.get(1),
                        Integer.parseInt(v.get(2)), v.get(3), store.seq++));
            }
            return;
        }
        if (upper.startsWith("INSERT OR REPLACE INTO PACKS")) {
            if (args != null && args.length >= 2) {
                store.packs.put(String.valueOf(args[0]), ((Number) args[1]).intValue());
                if (args.length >= 4) {
                    store.schemas.put(String.valueOf(args[0]), ((Number) args[3]).intValue());
                }
            }
            return;
        }
        if (upper.startsWith("INSERT")) return;
        throw new IllegalArgumentException("unsupported execSQL: " + s);
    }

    public SQLiteStatement compileStatement(String sql) {
        if (!sql.startsWith("INSERT INTO roads(pack,tile,cls,pts,tx,ty) VALUES(?")) {
            throw new IllegalArgumentException("unsupported statement: " + sql);
        }
        return new SQLiteStatement(this);
    }

    long insertRoad(String pack, String tile, int cls, String pts, long tx, long ty) {
        Row row = new Row(pack, tile, cls, pts, store.seq++);
        row.tx = tx;
        row.ty = ty;
        store.roads.add(row);
        return store.seq;
    }

    public int delete(String table, String where, String[] args) {
        String pack = args != null && args.length > 0 ? args[0] : "";
        if ("roads".equals(table)) {
            for (int i = store.roads.size() - 1; i >= 0; i--) {
                if (store.roads.get(i).pack.equals(pack)) store.roads.remove(i);
            }
        } else if ("packs".equals(table)) {
            store.packs.remove(pack);
        }
        return 0;
    }

    public Cursor rawQuery(String sql, String[] args) {
        String s = sql.trim();
        String upper = s.toUpperCase(Locale.ROOT);
        if (upper.startsWith("SELECT CLS,PTS FROM ROADS")
                || upper.startsWith("SELECT TILE,CLS,PTS FROM ROADS")) {
            boolean withTile = upper.startsWith("SELECT TILE");
            String pack = args[0];
            Set<String> tiles = new HashSet<>();
            boolean range = upper.contains("TX BETWEEN");
            for (int i = 1; i < args.length; i++) tiles.add(args[i]);
            List<Row> hits = new ArrayList<>();
            for (Row r : store.roads) {
                if (!r.pack.equals(pack)) continue;
                if (range) {
                    if (r.tx >= Long.parseLong(args[1]) && r.tx <= Long.parseLong(args[2])
                            && r.ty >= Long.parseLong(args[3]) && r.ty <= Long.parseLong(args[4])
                            && (!upper.contains("CLS IN (0,1)") || r.cls <= 1)) hits.add(r);
                } else if (tiles.contains(r.tile)) {
                    hits.add(r);
                }
            }
            // Reihenfolge des echten Index (pack,tile) nachbilden: ohne das wäre der
            // LIMIT-Fehler auf dem Host unsichtbar.
            Collections.sort(hits, new Comparator<Row>() {
                public int compare(Row a, Row b) {
                    int c = a.tile.compareTo(b.tile);
                    return c != 0 ? c : a.seq - b.seq;
                }
            });
            int limit = Integer.MAX_VALUE;
            Matcher m = Pattern.compile("LIMIT\\s+(\\d+)", Pattern.CASE_INSENSITIVE).matcher(s);
            if (m.find()) limit = Integer.parseInt(m.group(1));
            List<Object[]> out = new ArrayList<>();
            for (int i = 0; i < hits.size() && i < limit; i++) {
                Row r = hits.get(i);
                out.add(withTile ? new Object[]{r.tile, r.cls, r.pts}
                                 : new Object[]{r.cls, r.pts});
            }
            return new FakeCursor(out);
        }
        if (upper.startsWith("SELECT ROADS, IFNULL(SCHEMA,0) FROM PACKS")) {
            List<Object[]> out = new ArrayList<>();
            Integer n = store.packs.get(args[0]);
            if (n != null) out.add(new Object[]{n, store.schemas.getOrDefault(args[0], 0)});
            return new FakeCursor(out);
        }
        if (upper.equals("SELECT PACK FROM PACKS")) {
            List<Object[]> out = new ArrayList<>();
            for (String p : store.packs.keySet()) out.add(new Object[]{p});
            return new FakeCursor(out);
        }
        if (upper.startsWith("SELECT ROADS FROM PACKS")) {
            List<Object[]> out = new ArrayList<>();
            Integer n = store.packs.get(args[0]);
            if (n != null) out.add(new Object[]{n});
            return new FakeCursor(out);
        }
        if (upper.startsWith("SELECT COUNT(*), COUNT(DISTINCT TILE) FROM ROADS")) {
            int rows = 0;
            Set<String> tiles = new HashSet<>();
            for (Row r : store.roads) {
                if (r.pack.equals(args[0])) { rows++; tiles.add(r.tile); }
            }
            List<Object[]> out = new ArrayList<>();
            out.add(new Object[]{rows, tiles.size()});
            return new FakeCursor(out);
        }
        throw new IllegalArgumentException("unsupported rawQuery: " + s);
    }

    /** Zerlegt die VALUES-Liste der Batch-Inserts: ('a','b',2,'x,y;...'),... */
    private static List<List<String>> parseValues(String s) {
        List<List<String>> rows = new ArrayList<>();
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) i++;
            if (i >= n) break;
            if (s.charAt(i) != '(') throw new IllegalArgumentException("expected (: " + s.substring(i));
            i++;
            List<String> fields = new ArrayList<>();
            while (true) {
                while (i < n && Character.isWhitespace(s.charAt(i))) i++;
                if (i < n && s.charAt(i) == '\'') {
                    i++;
                    StringBuilder b = new StringBuilder();
                    while (i < n) {
                        char c = s.charAt(i++);
                        if (c == '\'') {
                            if (i < n && s.charAt(i) == '\'') { b.append('\''); i++; }
                            else break;
                        } else b.append(c);
                    }
                    fields.add(b.toString());
                } else {
                    int start = i;
                    while (i < n && s.charAt(i) != ',' && s.charAt(i) != ')') i++;
                    fields.add(s.substring(start, i).trim());
                }
                while (i < n && Character.isWhitespace(s.charAt(i))) i++;
                if (i < n && s.charAt(i) == ',') { i++; continue; }
                if (i < n && s.charAt(i) == ')') { i++; break; }
                throw new IllegalArgumentException("bad VALUES at " + i);
            }
            rows.add(fields);
        }
        return rows;
    }

    private static final class FakeCursor implements Cursor {
        private final List<Object[]> rows;
        private int pos = -1;
        FakeCursor(List<Object[]> rows) { this.rows = rows; }
        public boolean moveToFirst() { pos = rows.isEmpty() ? -1 : 0; return pos >= 0; }
        public boolean moveToNext() { pos++; return pos >= 0 && pos < rows.size(); }
        public int getInt(int column) { return ((Number) rows.get(pos)[column]).intValue(); }
        public String getString(int column) { return (String) rows.get(pos)[column]; }
        public void close() { }
    }
    public void enableWriteAheadLogging() { }
}
