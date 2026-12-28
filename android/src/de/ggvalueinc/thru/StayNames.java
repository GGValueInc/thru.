package de.ggvalueinc.thru;

import java.util.List;

/**
 * Names the user gave to single stays on the day list. A name belongs to the time span of
 * that one row, not to its coordinates: shops next to each other share a radius, so a name
 * tied to the spot would rename all of them. No Android dependency, so the rules run on
 * the JVM.
 */
public final class StayNames {

    private StayNames() { }

    public static final class Entry {
        public final long id;
        public final long start, end;
        public final double lat, lon;
        /** Empty: the user deleted the name, so the name of the area does not apply either. */
        public final String name;

        public Entry(long id, long start, long end, double lat, double lon, String name) {
            this.id = id;
            this.start = start;
            this.end = end;
            this.lat = lat;
            this.lon = lon;
            this.name = name == null ? "" : name.trim();
        }
    }

    public interface Store {
        /** All entries that touch the span, newest first. */
        List<Entry> touching(long start, long end);
        void insert(long start, long end, double lat, double lon, String name);
        void delete(long id);
    }

    /**
     * The entry for a stay, or null. The newest one wins that shares at least half of the
     * shorter span: a running stay keeps growing, a later rebuild may move its edges, and
     * one row can consist of several stays that were merged after naming.
     */
    public static Entry at(List<Entry> newestFirst, long start, long end) {
        for (Entry e : newestFirst) {
            long shared = Math.min(end, e.end) - Math.max(start, e.start);
            long shorter = Math.min(end - start, e.end - e.start);
            if (shared > 0 && shared * 2 >= shorter) return e;
        }
        return null;
    }

    /**
     * Names one row; an empty name deletes the name of this row. Entries that reach beyond
     * the row stay, because they still name its neighbours.
     */
    public static void set(Store store, long start, long end, double lat, double lon, String name) {
        for (Entry e : store.touching(start, end)) {
            if (e.start >= start && e.end <= end) store.delete(e.id);
        }
        store.insert(start, end, lat, lon, name == null ? "" : name.trim());
    }
}
