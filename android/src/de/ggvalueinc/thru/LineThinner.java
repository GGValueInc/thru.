package de.ggvalueinc.thru;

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
    /** The page drops a point more than 3 km from the one before, so a straight road keeps some. */
    static final double MAX_EDGE = 2500;

    private static final double M = Math.toRadians(1) * 6371000;

    private LineThinner() { }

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
