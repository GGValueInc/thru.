package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the stretches of a day on which the phone was carried by a vehicle or a bike:
 * it moves on, but nobody takes the steps for it. Such a stretch becomes one section
 * before anything is classified, halts included. Point by point a city bus falls apart
 * into pieces under 90 seconds, which the clean-up then folded into the walk or stay
 * before them.
 *
 * <p>If both ends lie at stations that share a line, the ride is public transport and
 * carries that line as a hint. Where it went and how fast it was tell the kind of transport,
 * not the station it started at. No Android dependency, so this can be checked on the JVM.</p>
 */
final class Rides {

    private Rides() { }

    /** Slower than this (4.3 km/h) counts as standing, not riding. */
    static final double MIN_SPD = 1.2;
    /** A ride is faster than this at least once; walking never is. */
    static final double PEAK_SPD = 3.0;
    /** Metres per step nobody reaches on foot; joggers take 1.0 to 1.5. */
    static final double MAX_STRIDE = 2.0;
    /** Without a reported speed only a jump this long is movement, not location noise. */
    static final double JUMP_M = 150;
    /** Longest silence a single jump may span. */
    static final long MAX_JUMP_MS = 15 * 60 * 1000L;
    /** Red lights and stops on the way. */
    static final long MAX_HALT_MS = 2 * 60 * 1000L;
    /** The step rate rising to this many per minute means getting off. */
    static final int FOOT_CAD = 20;
    static final double MIN_DIST = 200;

    /** How far a ride may start or end from the platform. */
    static final double ANCHOR_M = 60;
    /** The same at a railway station. */
    static final double RAILWAY_M = 120;
    /** The last fix in motion can lie short of the stop; look this much further. */
    static final long ARRIVE_MS = 60 * 1000L;

    /** Points first..last belong to the ride; it departs at point first - 1. */
    static final class Ride {
        int first, last;
        /** See {@link Stations#between}; null without a common line. */
        String line;
        /** The two stations of that line; null without one. */
        Stations.Hit[] stations;
        /** Distance of both ends to their stations as shares of the one allowed, added up. */
        double off;
    }

    static List<Ride> find(List<Seg.P> pts, List<Boolean> inStay, Stations stations) {
        List<Ride> out = new ArrayList<>();
        int i = 1;
        while (i < pts.size()) {
            if (speed(pts.get(i - 1), pts.get(i)) <= 0) { i++; continue; }
            Ride r = new Ride();
            r.first = i;
            r.last = i;
            double dist = 0, peak = 0;
            for (int j = i; j < pts.size(); j++) {
                Seg.P a = pts.get(j - 1), b = pts.get(j);
                double v = speed(a, b);
                if (v > 0) {
                    r.last = j;
                    peak = Math.max(peak, v);
                    dist += Seg.dist(a.lat, a.lon, b.lat, b.lon);
                    if (inStay.get(j)) break;               // arrived
                } else if (inStay.get(j) || onFoot(a, b)
                        || b.ts - pts.get(r.last).ts > MAX_HALT_MS) {
                    break;
                }
            }
            if (peak >= PEAK_SPD && dist >= MIN_DIST) {
                anchor(r, pts, stations);
                out.add(r);
            }
            i = r.last + 1;
        }
        return out;
    }

    private static void anchor(Ride r, List<Seg.P> pts, Stations stations) {
        Seg.P a = pts.get(r.first - 1);
        Map<Object, Stations.Hit> from = stations.ends(a.lat, a.lon, ANCHOR_M, RAILWAY_M), to = new HashMap<>();
        if (from.isEmpty()) return;
        long until = pts.get(r.last).ts + ARRIVE_MS;
        for (int i = r.last; i < pts.size() && pts.get(i).ts <= until; i++) {
            Seg.P p = pts.get(i);
            if (i > r.last && onFoot(pts.get(i - 1), p)) break;
            for (Map.Entry<Object, Stations.Hit> e : stations.ends(p.lat, p.lon, ANCHOR_M, RAILWAY_M).entrySet()) {
                Stations.Hit h = to.get(e.getKey());
                if (h == null || e.getValue().share < h.share) to.put(e.getKey(), e.getValue());
            }
        }
        r.line = Stations.between(from, to, a.ts, pts.get(r.last).ts, pace(r, pts));
        r.stations = Stations.pair(from, to, a.ts, pts.get(r.last).ts);
        r.off = closest(from) + closest(to);
    }

    private static Stations.Pace pace(Ride r, List<Seg.P> pts) {
        Seg.P a = pts.get(r.first - 1), b = pts.get(r.last);
        long silence = 0;
        double top = 0;
        for (int i = r.first; i <= r.last; i++) {
            Seg.P p = pts.get(i - 1), q = pts.get(i);
            silence = Math.max(silence, q.ts - p.ts);
            if (!p.spdComputed && !q.spdComputed) top = Math.max(top, Math.min(p.spd, q.spd));
        }
        return new Stations.Pace(Seg.dist(a.lat, a.lon, b.lat, b.lon), b.ts - a.ts, silence, top);
    }

    private static double closest(Map<Object, Stations.Hit> hits) {
        double d = 1;
        for (Stations.Hit h : hits.values()) d = Math.min(d, h.share);
        return d;
    }

    /**
     * Speed of the step from a to b if it was ridden, else 0. Underground there is no
     * reported speed, only a jump; what the location error could explain is taken off.
     * The step rate covers the last 60 seconds, so it is still falling after boarding and
     * already rising on arrival: the stride decides, not a rate of exactly 0.
     */
    static double speed(Seg.P a, Seg.P b) {
        long dt = b.ts - a.ts;
        if (dt <= 0 || dt > MAX_JUMP_MS) return 0;
        double v;
        if (b.spd > 0 && !b.spdComputed) {
            v = b.spd;
        } else {
            double d = Seg.dist(a.lat, a.lon, b.lat, b.lon);
            if (d < JUMP_M) return 0;
            v = (d - a.acc - b.acc) / (dt / 1000.0);
        }
        if (v < MIN_SPD) return 0;
        return b.cad > 0 && v * 60 / b.cad <= MAX_STRIDE ? 0 : v;
    }

    private static boolean onFoot(Seg.P a, Seg.P b) {
        return b.cad >= FOOT_CAD && b.cad > a.cad;
    }
}
