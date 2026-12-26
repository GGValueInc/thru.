package de.ggvalueinc.thru;

/**
 * Decides what an incoming fix means relative to the last recorded position
 * (the anchor). Without this a phone lying at home draws a track out of pure
 * location noise (feedback on 0.28.6).
 *
 * <p>This is deliberately not a moving average: averaging cuts corners and
 * shortens real routes. A fix is either a new position (stored unchanged),
 * confirms the anchor (stored rarely, at the anchor coordinates) or is noise.</p>
 *
 * <p>No Android dependency, so it can be tested on the JVM.</p>
 */
public final class FixFilter {

    /** A new position: store the fix as it is. */
    public static final int STORE = 0;
    /** Still there: store a heartbeat at the anchor so the stay keeps its duration. */
    public static final int HEARTBEAT = 1;
    /** Still there, heartbeat not due yet: accept the fix, store nothing. */
    public static final int HOLD = 2;
    /** Coarse fix away from the anchor without evidence of movement. */
    public static final int REJECT = 3;

    /** Fixes less accurate than this never draw a track on their own. */
    static final double FINE_ACC = 50;
    static final double GOOD_ACC = 30;
    /** Below the 240 s after which Seg cuts a segment in two. */
    static final long HEARTBEAT_MS = 60000;
    /** Coarse fixes that stay away this long are a real relocation (no GPS, e.g. train). */
    static final long RELOCATE_MS = 10 * 60000L;
    static final int RELOCATE_FIXES = 3;
    static final double MIN_RADIUS = 30;

    private boolean anchored = false;
    private double lat, lon, acc;
    private long storedTs;
    private long awaySince = 0;
    private int awayCount = 0;

    public double lat() { return lat; }
    public double lon() { return lon; }
    public double acc() { return acc; }

    public int offer(long ts, double fLat, double fLon, double fAcc, double spd,
                     int cad, double mot, boolean gps) {
        if (!anchored) return store(ts, fLat, fLon, fAcc);
        double d = Seg.dist(lat, lon, fLat, fLon);
        boolean inside = d <= Math.max(MIN_RADIUS, fAcc + acc);
        boolean sensorsMoving = cad >= 25 || mot >= 0.35;

        if (inside) {
            // A clearly better fix replaces a coarse anchor.
            if (fAcc <= GOOD_ACC && acc > GOOD_ACC) return store(ts, fLat, fLon, fAcc);
            // A good fix with steps or speed is real movement, even close by.
            if (fAcc <= FINE_ACC && (sensorsMoving || spd >= 0.5)) return store(ts, fLat, fLon, fAcc);
            awaySince = 0;
            awayCount = 0;
            if (ts - storedTs < HEARTBEAT_MS) return HOLD;
            storedTs = ts;
            return HEARTBEAT;
        }

        if (fAcc <= FINE_ACC) return store(ts, fLat, fLon, fAcc);
        // Coarse GPS may follow real movement; coarse network may not.
        if (gps && (sensorsMoving || spd >= 1.5)) return store(ts, fLat, fLon, fAcc);
        if (awayCount == 0) awaySince = ts;
        awayCount++;
        if (awayCount >= RELOCATE_FIXES && ts - awaySince >= RELOCATE_MS) {
            return store(ts, fLat, fLon, fAcc);
        }
        return REJECT;
    }

    private int store(long ts, double fLat, double fLon, double fAcc) {
        anchored = true;
        lat = fLat;
        lon = fLon;
        acc = fAcc;
        storedTs = ts;
        awaySince = 0;
        awayCount = 0;
        return STORE;
    }
}
