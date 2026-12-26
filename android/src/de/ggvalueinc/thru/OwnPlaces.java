package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.List;

/**
 * The user's places: one entry has a name, coordinates and a radius, stored in the
 * favorites table. Only entries typed into the form ({@link #MANUAL}) appear in "Places I
 * care about"; names given on a day row ({@link #AUTO}) just label the stay. The old name
 * table still labels spots that no entry covers. No Android dependency, so the rules run
 * on the JVM.
 */
public final class OwnPlaces {

    private OwnPlaces() { }

    /** Radius of an entry created by the pencil or taken over from the old name table. */
    public static final int DEFAULT_RADIUS_M = 80;

    /** Added through the form, listed in Settings. */
    public static final String MANUAL = "manual";
    /** Created by naming a stay or taken over from the old name table; never listed. */
    public static final String AUTO = "auto";

    public static final class Entry {
        public final long id;
        public final String name;
        public final double lat, lon;
        public final int radius;
        /** {@link #MANUAL} or {@link #AUTO}; null for a row stored before the distinction. */
        public final String source;

        public Entry(long id, String name, double lat, double lon, int radius, String source) {
            this.id = id;
            this.name = name == null ? "" : name.trim();
            this.lat = lat;
            this.lon = lon;
            this.radius = radius;
            this.source = source;
        }
    }

    public interface Store {
        List<Entry> entries();
        /** Adds an {@link #AUTO} entry. The form writes its {@link #MANUAL} ones directly. */
        void insert(String name, double lat, double lon, int radius);
        void rename(long id, String name);
        void setSource(long id, String source);
        /** All rows of the old name table, looked at or not, newest first. */
        List<Entry> legacy();
        /** Rows of the old name table that were never looked at, newest first. */
        List<Entry> pendingLegacy();
        /** Remembers a row as handled. The row itself stays where it is. */
        void markLegacy(Entry row);
    }

    /**
     * Source of a row stored without one. The pencil and the takeover always used
     * {@link #DEFAULT_RADIUS_M}, so only another radius proves that the user entered it.
     */
    public static String sourceOfOldRow(int radius) {
        return radius == DEFAULT_RADIUS_M ? AUTO : MANUAL;
    }

    /** What "Places I care about" shows. */
    public static List<Entry> listed(List<Entry> all) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : all) if (MANUAL.equals(e.source)) out.add(e);
        return out;
    }

    /**
     * The name of a stay, or "" if there is none. An entry covering the point decides,
     * even without a name; otherwise the nearest row of the old table within the radius.
     */
    public static String nameAt(List<Entry> all, List<Entry> legacy, double lat, double lon) {
        Entry own = at(all, lat, lon);
        if (own != null) return own.name;
        String best = "";
        double bestD = DEFAULT_RADIUS_M;
        for (Entry row : legacy) {
            double d = Seg.dist(lat, lon, row.lat, row.lon);
            if (d < bestD && !row.name.isEmpty()) { best = row.name; bestD = d; }
        }
        return best;
    }

    /**
     * The entry whose radius contains the point: named before unnamed, then manual before
     * auto, then the nearest.
     */
    public static Entry at(List<Entry> all, double lat, double lon) {
        Entry best = null;
        double bestD = 0;
        for (Entry e : all) {
            double d = Seg.dist(lat, lon, e.lat, e.lon);
            if (d > e.radius) continue;
            boolean better = best == null || rank(e) > rank(best)
                    || (rank(e) == rank(best) && d < bestD);
            if (better) { best = e; bestD = d; }
        }
        return best;
    }

    private static int rank(Entry e) {
        return (e.name.isEmpty() ? 0 : 2) + (MANUAL.equals(e.source) ? 1 : 0);
    }

    /** The pencil: finds the place by its coordinates or creates it, then sets the name. */
    public static void name(Store store, double lat, double lon, String name) {
        migrate(store);
        String clean = name == null ? "" : name.trim();
        Entry e = at(store.entries(), lat, lon);
        if (e != null) {
            store.rename(e.id, clean);
        } else if (!clean.isEmpty()
                // Clearing a name that only the old table holds needs an empty entry to hide it.
                || !nameAt(store.entries(), store.legacy(), lat, lon).isEmpty()) {
            store.insert(clean, lat, lon, DEFAULT_RADIUS_M);
        }
    }

    /** Gives rows without a source one. Rows that have one are left alone. */
    public static void classify(Store store) {
        for (Entry e : store.entries()) {
            if (e.source == null) store.setSource(e.id, sourceOfOldRow(e.radius));
        }
    }

    /**
     * Takes names from the old table over, each row exactly once: without the mark a
     * place deleted from the list would come back on the next read. A row is skipped if
     * an entry already covers it. Among the rows themselves the newest wins when two are
     * closer than one stay distance, or carry the same name within the default radius.
     */
    public static void migrate(Store store) {
        classify(store);
        List<Entry> pending = store.pendingLegacy();
        if (pending.isEmpty()) return;
        List<Entry> existing = store.entries();
        List<Entry> taken = new ArrayList<>();
        for (Entry row : pending) {
            if (!row.name.isEmpty() && at(existing, row.lat, row.lon) == null && !covered(taken, row)) {
                store.insert(row.name, row.lat, row.lon, DEFAULT_RADIUS_M);
                taken.add(row);
            }
            store.markLegacy(row);
        }
    }

    private static boolean covered(List<Entry> taken, Entry row) {
        for (Entry t : taken) {
            double d = Seg.dist(t.lat, t.lon, row.lat, row.lon);
            if (d < Places.SAME_PLACE_M) return true;
            if (d <= DEFAULT_RADIUS_M && t.name.equalsIgnoreCase(row.name)) return true;
        }
        return false;
    }
}
