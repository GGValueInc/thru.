package de.ggvalueinc.thru;

/**
 * Smooths the drawn track while it is being recorded. Fed one fix at a time in order,
 * it only looks back, so a part of the line that is already drawn never moves again.
 * The recorded points stay as they are.
 *
 * <p>One Kalman gain for both axes: a fix pulls the position by its accuracy relative
 * to how far one can have moved since the last fix. A 22 m network fix between two 4 m
 * GPS fixes therefore hardly moves the line, a good fix is followed almost fully. At
 * vehicle speed fixes pass unchanged, so a drive has no lag and keeps its corners.</p>
 *
 * <p>No Android dependency, so it can be tested on the JVM.</p>
 */
final class TrackSmoother {

    /** Less accurate fixes are not drawn while better ones are around. */
    static final double MAX_ACC = 50;
    /** After this long without a better fix a coarse one is used again. */
    static final long COARSE_AFTER_MS = 120000;
    /** From this speed on (m/s) fixes pass unchanged. */
    static final double FAST = 3;
    /** A speed reported by the device counts only up to this accuracy. */
    static final double SPEED_ACC = 30;
    /** Movement to expect between two fixes on foot, in m/s. */
    static final double WALK = 2;
    /** Standstill: the line moves on only after this distance (m), more if uncertain. */
    static final double HOLD_MIN = 4, HOLD_MAX = 15;
    /** A jump without a reported speed needs a second fix, unless the last one is this old. */
    static final long CONFIRM_MS = 60000;

    private boolean started, fast, jumpPending;
    private double lat, lon, var;
    private long ts, fineTs;
    private double drawnLat, drawnLon;

    /** Continue from a known position, such as the centre of a stay. */
    void anchor(long atTs, double aLat, double aLon, double acc) {
        set(atTs, aLat, aLon, acc);
        fast = false;
        fineTs = atTs;
        drawnLat = aLat;
        drawnLon = aLon;
    }

    /** The point to draw for this fix, or null if the line stays where it is. */
    Seg.P offer(Seg.P p) {
        double acc = Math.max(p.acc > 0 ? p.acc : 20, 3);
        if (acc > MAX_ACC && started && p.ts - fineTs < COARSE_AFTER_MS) return null;
        if (!started) {
            anchor(p.ts, p.lat, p.lon, acc);
            return drawn(p);
        }
        if (acc <= MAX_ACC) fineTs = p.ts;

        double dt = Math.max(0, p.ts - ts) / 1000.0;
        double d = Seg.dist(lat, lon, p.lat, p.lon);
        boolean reported = p.spd >= FAST && !p.spdComputed && acc <= SPEED_ACC;
        // Speed that remains after both positions used up their inaccuracy.
        boolean jump = (d - acc - Math.sqrt(var)) / Math.max(dt, 1) >= FAST;
        if (jump && !reported && !fast && !jumpPending && p.ts - ts < CONFIRM_MS) {
            jumpPending = true;
            return null;
        }
        if (jump || reported) {
            set(p.ts, p.lat, p.lon, acc);
            fast = true;
        } else {
            double grown = var + dt * WALK * WALK;
            double gain = grown / (grown + acc * acc);
            set(p.ts, lat + gain * (p.lat - lat), lon + gain * (p.lon - lon),
                    Math.sqrt((1 - gain) * grown));
            fast = false;
        }

        double hold = Math.max(HOLD_MIN, Math.min(HOLD_MAX, 1.5 * Math.sqrt(var)));
        if (!fast && Seg.dist(drawnLat, drawnLon, lat, lon) < hold) return null;
        drawnLat = lat;
        drawnLon = lon;
        return drawn(p);
    }

    private void set(long atTs, double aLat, double aLon, double acc) {
        started = true;
        jumpPending = false;
        ts = atTs;
        lat = aLat;
        lon = aLon;
        var = acc * acc;
    }

    /** A new point: the recorded one must not change. */
    private Seg.P drawn(Seg.P p) {
        Seg.P q = new Seg.P();
        q.ts = p.ts;
        q.lat = lat;
        q.lon = lon;
        q.acc = Math.sqrt(var);
        q.spd = p.spd;
        return q;
    }
}
