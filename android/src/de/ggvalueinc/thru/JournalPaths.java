package de.ggvalueinc.thru;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Journal rules without Android dependencies: folders, file names and which
 * medium belongs to which row of the day.
 *
 * <p>Neither stops nor legs have a stable ID: the day chain is rebuilt from raw
 * points, so centres and start times move. A medium therefore keeps an anchor.
 * A place is found again by distance to its anchor, a movement by the anchor
 * time lying inside the row.</p>
 */
public final class JournalPaths {

    private JournalPaths() { }

    public static final String PLACE = "place";
    public static final String MOVEMENT = "movement";
    public static final String IMAGE = "image";
    public static final String AUDIO = "audio";
    /** A note is a plain UTF-8 text file in its own folder, next to images and audio. */
    public static final String NOTE = "note";

    /** A stored medium, without its file. */
    public static class Media {
        public long id;
        public String ownerType, ownerId, kind, path;
        /** Text of a note (kind "note"); the same text is also in its .txt file. */
        public String text;
        public long created, anchorTs;
        public double lat, lon;
    }

    /** A row of the day list, or the target of a new medium. */
    public static class Row {
        public String type;
        public long start, end;
        public double lat, lon;

        public long mid() { return start + (end - start) / 2; }
    }

    static String stamp(long ms) {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(ms));
    }

    /** {@code 20261225-134512.jpg}; further files of the same second get -2, -3. */
    public static String fileName(String kind, long ms, int attempt) {
        return fileName(ms, attempt, AUDIO.equals(kind) ? "m4a" : NOTE.equals(kind) ? "txt" : "jpg");
    }

    /** Same pattern for imported files, which keep their own extension. */
    public static String fileName(long ms, int attempt, String ext) {
        return stamp(ms) + (attempt > 1 ? "-" + attempt : "") + "." + ext;
    }

    /** Folder relative to the app files dir. IDs are generated here, never user text. */
    public static String dir(String ownerType, String ownerId, String kind) {
        if (ownerId == null || !ownerId.matches("[pm][0-9]+")) {
            throw new IllegalArgumentException("bad owner id");
        }
        return "journal/" + (PLACE.equals(ownerType) ? "places/" : "movements/") + ownerId
                + (AUDIO.equals(kind) ? "/audio" : NOTE.equals(kind) ? "/notes" : "/images");
    }

    /** ID of the nearest place anchor within {@link Places#SAME_PLACE_M}, or null. */
    public static String placeAt(List<Media> all, double lat, double lon) {
        String best = null;
        double bestD = Places.SAME_PLACE_M;
        for (Media m : all) {
            if (!PLACE.equals(m.ownerType)) continue;
            double d = Seg.dist(lat, lon, m.lat, m.lon);
            if (d <= bestD) { bestD = d; best = m.ownerId; }
        }
        return best;
    }

    /** Owner of a new medium: an existing one that matches the row, else a new one. */
    public static Media owner(List<Media> all, Row row) {
        Media out = new Media();
        out.ownerType = PLACE.equals(row.type) ? PLACE : MOVEMENT;
        String known = null;
        if (PLACE.equals(out.ownerType)) {
            known = placeAt(all, row.lat, row.lon);
        } else {
            for (Media m : of(all, row)) { known = m.ownerId; break; }
        }
        out.lat = row.lat;
        out.lon = row.lon;
        out.anchorTs = row.mid();
        if (known != null) {
            out.ownerId = known;
            // All media of a place share one anchor position, so it cannot creep along.
            if (PLACE.equals(out.ownerType)) {
                for (Media m : all) {
                    if (PLACE.equals(m.ownerType) && known.equals(m.ownerId)) {
                        out.lat = m.lat;
                        out.lon = m.lon;
                        break;
                    }
                }
            }
        } else {
            out.ownerId = (PLACE.equals(out.ownerType) ? "p" : "m") + row.mid();
        }
        return out;
    }

    /** All media shown on one row. */
    public static List<Media> of(List<Media> all, Row row) {
        List<Media> out = new ArrayList<>();
        if (PLACE.equals(row.type)) {
            String id = placeAt(all, row.lat, row.lon);
            if (id == null) return out;
            // Ein Ortsbild gilt nur für den Tag, an dem es entstanden ist.
            for (Media m : all) {
                if (PLACE.equals(m.ownerType) && id.equals(m.ownerId)
                        && Days.sameDay(m.anchorTs, row.start)) {
                    out.add(m);
                }
            }
        } else {
            for (Media m : all) {
                if (MOVEMENT.equals(m.ownerType) && m.anchorTs >= row.start && m.anchorTs <= row.end) {
                    out.add(m);
                }
            }
        }
        return out;
    }

    /**
     * Media anchored in [from, to) that no row shows, for example after the chain
     * was rebuilt differently. They must stay reachable.
     */
    public static List<Media> loose(List<Media> all, List<Row> rows, long from, long to) {
        List<Media> shown = new ArrayList<>();
        for (Row r : rows) shown.addAll(of(all, r));
        List<Media> out = new ArrayList<>();
        for (Media m : all) {
            if (m.anchorTs >= from && m.anchorTs < to && !shown.contains(m)) out.add(m);
        }
        return out;
    }
}
