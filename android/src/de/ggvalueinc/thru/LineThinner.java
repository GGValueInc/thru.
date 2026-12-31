package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.List;

/**
 * Leaves out the points of the map line that do not change its shape (Douglas-Peucker).
 * The line may move by a few metres, never by more than the last value of {@link #BUDGET}.
 *
 * <p>No Android dependency, so it can be tested on the JVM.</p>
 */
final class LineThinner {

    /** How far a left out point may be from the line, in metres; the next one only above {@link #MANY}. */
    static final double[] BUDGET = {3, 5, 8};
    /** Up to this many points the first budget is good enough. */
    static final int MANY = 800;
    /** Points further apart than this have a gap between them; no line is drawn across it. */
    static final double GAP = 3000;
    /** Below {@link #GAP}: a straight road keeps some points, or it would look like a gap. */
    static final double MAX_EDGE = 2500;
    /** Metres per second; nothing on the ground is faster. */
    private static final double IMPOSSIBLE = 100;

    private static final double M = Math.toRadians(1) * 6371000;

    private LineThinner() { }

    /**
     * The line without single stray fixes: far away, reached and left faster than anything
     * travels, with the neighbours close together. A real place after a gap stays.
     */
    static List<Seg.P> withoutStrays(List<Seg.P> line) {
        List<Seg.P> out = new ArrayList<>();
        for (int i = 0; i < line.size(); i++) {
            Seg.P p = line.get(i);
            if (!out.isEmpty() && i + 1 < line.size()) {
                Seg.P a = out.get(out.size() - 1), b = line.get(i + 1);
                if (far(a, p) && far(p, b) && Seg.dist(a.lat, a.lon, b.lat, b.lon) <= GAP) continue;
            }
            out.add(p);
        }
        return out;
    }

    private static boolean far(Seg.P a, Seg.P b) {
        double d = Seg.dist(a.lat, a.lon, b.lat, b.lon);
        return d > GAP && d > IMPOSSIBLE * (b.ts - a.ts) / 1000.0;
    }

    /**
     * Splits the drawn points {lat, lon, color} at every gap.
     *
     * @return {first, last} index of each piece; both are the same for a point between two gaps
     */
    static List<int[]> pieces(List<double[]> path) {
        List<int[]> out = new ArrayList<>();
        for (int i = 0, from = 0; i < path.size(); i++) {
            if (i + 1 < path.size()) {
                double[] a = path.get(i), b = path.get(i + 1);
                if (Seg.dist(a[0], a[1], b[0], b[1]) <= GAP) continue;
            }
            out.add(new int[]{from, i});
            from = i + 1;
        }
        return out;
    }

    /**
     * Indices of the points to draw, in order, always with the first and the last.
     *
     * @param color of the line that leads to each point; a point where it changes stays
     */
    static int[] keep(List<Seg.P> line, int[] color) {
        int n = line.size();
        int[] out = new int[0];
        for (double budget : BUDGET) {
            boolean[] keep = new boolean[n];
            int count = 0;
            for (int from = 0, i = 0; i < n; i++) {
                if (i > 0 && i + 1 < n && color[i + 1] == color[i]) continue;
                keep[i] = true;
                thin(line, keep, from, i, budget);
                from = i;
            }
            for (boolean k : keep) if (k) count++;
            out = new int[count];
            for (int i = 0, o = 0; i < n; i++) if (keep[i]) out[o++] = i;
            if (count <= MANY) break;
        }
        return out;
    }

    /** Marks what is needed between two kept points. With a stack: a day has thousands of points. */
    private static void thin(List<Seg.P> line, boolean[] keep, int from, int to, double budget) {
        java.util.ArrayDeque<int[]> open = new java.util.ArrayDeque<>();
        open.push(new int[]{from, to});
        while (!open.isEmpty()) {
            int[] r = open.pop();
            if (r[1] - r[0] < 2) continue;
            Seg.P a = line.get(r[0]), b = line.get(r[1]);
            int far = -1;
            double most = budget;
            for (int i = r[0] + 1; i < r[1]; i++) {
                double d = offset(line.get(i), a, b);
                if (d > most) { most = d; far = i; }
            }
            if (far < 0) {
                if (Seg.dist(a.lat, a.lon, b.lat, b.lon) <= MAX_EDGE) continue;
                far = (r[0] + r[1]) / 2;
            }
            keep[far] = true;
            open.push(new int[]{r[0], far});
            open.push(new int[]{far, r[1]});
        }
    }

    /** Metres from p to the straight line between a and b, not beyond its ends. */
    static double offset(Seg.P p, Seg.P a, Seg.P b) {
        double k = M * Math.cos(Math.toRadians(p.lat));
        double ax = (a.lon - p.lon) * k, ay = (a.lat - p.lat) * M;
        double dx = (b.lon - a.lon) * k, dy = (b.lat - a.lat) * M;
        double l = dx * dx + dy * dy;
        double t = l == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l));
        return Math.hypot(ax + t * dx, ay + t * dy);
    }
}
