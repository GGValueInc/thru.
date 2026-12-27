import de.ggvalueinc.thru.Places;
import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The drawn line: noise out, real movement in, recorded points untouched. */
public class TrackSmootherTest {

    static final double LAT = 48.45, LON = 12.35, M = 111320.0;
    static final double COS = Math.cos(Math.toRadians(LAT));
    static final long T0 = 1700000000000L;
    static boolean failed = false;

    static Seg.P fix(double s, double north, double east, double acc, double spd) {
        Seg.P p = new Seg.P();
        p.ts = T0 + (long) (s * 1000);
        p.lat = LAT + north / M;
        p.lon = LON + east / (M * COS);
        p.acc = acc;
        p.spd = spd;
        return p;
    }

    static double north(Seg.P p) { return (p.lat - LAT) * M; }
    static double east(Seg.P p) { return (p.lon - LON) * M * COS; }

    static double length(List<Seg.P> l) {
        double m = 0;
        for (int i = 1; i < l.size(); i++) {
            m += Seg.dist(l.get(i - 1).lat, l.get(i - 1).lon, l.get(i).lat, l.get(i).lon);
        }
        return m;
    }

    static double maxEast(List<Seg.P> l) {
        double m = 0;
        for (Seg.P p : l) m = Math.max(m, Math.abs(east(p)));
        return m;
    }

    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "OK   " : "FAIL ") + name + " (" + detail + ")");
        failed |= !ok;
    }

    /** As the app does it: segments first, then the line. */
    static List<Seg.P> line(List<Seg.P> pts) {
        Seg.build(pts);
        return Seg.drawable(pts);
    }

    /** Metres as the app counts them. */
    static double counted(List<Seg.P> pts) {
        double m = 0;
        for (Seg.S s : Seg.build(pts)) m += s.dist;
        return m;
    }

    public static void main(String[] a) {
        // Straight walk north, 4 m GPS every 7 s; every fifth step a 22 m network fix 20 m aside.
        List<Seg.P> walk = new ArrayList<>();
        for (int i = 0; i <= 100; i++) {
            walk.add(fix(i * 7, i * 7, 0, 4, i % 2 == 0 ? 1.0 : 0));
            if (i % 5 == 0) walk.add(fix(i * 7 + 1, i * 7 + 1, i % 10 == 0 ? 20 : -20, 22, 0));
        }
        double rawLen = length(walk);
        double[] before = new double[walk.size()];
        for (int i = 0; i < before.length; i++) before[i] = walk.get(i).lat * 1000 + walk.get(i).lon;
        List<Seg.P> w = line(walk);
        check("network fixes make no spikes", maxEast(w) < 3 && Math.abs(length(w) - 700) < 20,
                Math.round(rawLen) + " -> " + Math.round(length(w)) + " m, aside " + maxEast(w));
        boolean same = true;
        for (int i = 0; i < before.length; i++) {
            same &= before[i] == walk.get(i).lat * 1000 + walk.get(i).lon;
        }
        check("recorded points unchanged", same, before.length + " points");

        double walked = counted(walk);
        check("distance follows the line", Math.abs(walked - 700) < 20, Math.round(walked) + " m of 700");

        // A short halt with more metres than the walk must not turn the leg into "still"
        Seg.S halt = new Seg.S(), rest = new Seg.S();
        halt.mode = Seg.STILL; halt.start = 0; halt.end = 100000; halt.dist = 90;
        rest.mode = Seg.WALK; rest.start = 100000; rest.end = 200000; rest.dist = 60;
        List<Places.Item> leg = Places.build(java.util.Arrays.asList(halt, rest), walk);
        check("halt does not name the leg", leg.size() == 1 && Seg.WALK.equals(leg.get(0).leg.mode)
                && leg.get(0).leg.dist == 150, leg.get(0).leg.mode + " " + leg.get(0).leg.dist + " m");

        // Drive around a corner, 14 m/s, a fix every second: every fix stays where it is.
        List<Seg.P> drive = new ArrayList<>();
        for (int i = 0; i <= 200; i++) {
            double m = i * 14;
            drive.add(fix(i, Math.min(m, 1400), Math.max(0, m - 1400), 10, 14));
        }
        List<Seg.P> d = line(drive);
        double worst = 0;
        for (Seg.P p : d) {
            Seg.P r = drive.get((int) ((p.ts - T0) / 1000));
            worst = Math.max(worst, Seg.dist(p.lat, p.lon, r.lat, r.lon));
        }
        check("drive without lag", worst < 0.01 && d.size() == drive.size(), "lag " + worst + " m");

        double driven = counted(drive);
        check("drive keeps its distance", Math.abs(driven - 2800) < 30, Math.round(driven) + " m of 2800");

        // The same without reported speed (import): complete, at most one fix late.
        List<Seg.P> imported = new ArrayList<>();
        for (int i = 0; i <= 60; i++) imported.add(fix(i * 5, i * 70, 0, 10, 0));
        List<Seg.P> im = line(imported);
        check("drive without speed", Math.abs(length(im) - 4200) < 5 && im.size() >= 59, im.size() + " points");

        // One jump far beyond its claimed accuracy is not drawn.
        List<Seg.P> jump = new ArrayList<>();
        for (int i = 0; i <= 60; i++) jump.add(fix(i * 7, i * 9, i == 30 ? 200 : 0, 5, 1.2));
        check("single jump left out", maxEast(line(jump)) < 3, "aside " + maxEast(Seg.drawable(jump)));

        // A coarse fix is left out while better ones arrive, but used when nothing else does.
        List<Seg.P> coarse = new ArrayList<>();
        for (int i = 0; i <= 60; i++) coarse.add(fix(i * 7, i * 9, i % 6 == 3 ? 60 : 0, i % 6 == 3 ? 70 : 5, 1.2));
        check("70 m fix left out", maxEast(line(coarse)) < 0.5, "aside " + maxEast(Seg.drawable(coarse)));
        List<Seg.P> only = new ArrayList<>();
        for (int i = 0; i <= 20; i++) only.add(fix(i * 180, i * 1500, 0, 70, 0));
        check("coarse only is still drawn", length(line(only)) > 28000, Math.round(length(Seg.drawable(only))) + " m");

        // Short standstill, too short for a stay: the line does not wander.
        Random rnd = new Random(3);
        List<Seg.P> still = new ArrayList<>();
        for (int i = 0; i < 24; i++) still.add(fix(i * 7, rnd.nextGaussian() * 5, rnd.nextGaussian() * 5, 8, 0));
        check("standstill holds", length(line(still)) < 0.15 * length(still),
                Math.round(length(still)) + " -> " + Math.round(length(Seg.drawable(still))) + " m");

        // Live: the line of the first n fixes is the start of the line of all fixes.
        List<Seg.P> live = Seg.drawable(walk);
        boolean prefix = true;
        for (int n = 1; n <= walk.size(); n++) {
            List<Seg.P> part = Seg.drawable(walk.subList(0, n));
            for (int i = 0; i < part.size(); i++) {
                prefix &= part.get(i).ts == live.get(i).ts && part.get(i).lat == live.get(i).lat
                        && part.get(i).lon == live.get(i).lon;
            }
        }
        check("drawn part never moves again", prefix, walk.size() + " steps");

        if (failed) System.exit(1);
    }
}
