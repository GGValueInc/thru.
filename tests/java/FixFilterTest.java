import de.ggvalueinc.thru.FixFilter;
import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A day at home must not become a route; walks, drives and train rides must survive. */
public class FixFilterTest {

    static final double LAT = 48.45, LON = 12.35, M = 111320.0;
    static final long T0 = 1700000000000L;

    static class Run {
        final FixFilter f = new FixFilter();
        final List<Seg.P> raw = new ArrayList<>(), kept = new ArrayList<>();
        long ts = T0;
        int rejected = 0;

        void fix(long stepS, double north, double east, double acc, double spd, int cad,
                 double mot, boolean gps) {
            ts += stepS * 1000;
            Seg.P p = point(ts, LAT + north / M, LON + east / (M * Math.cos(Math.toRadians(LAT))),
                    acc, spd, cad, mot);
            raw.add(p);
            int v = f.offer(ts, p.lat, p.lon, acc, spd, cad, mot, gps);
            if (v == FixFilter.STORE) kept.add(point(ts, p.lat, p.lon, acc, spd, cad, mot));
            if (v == FixFilter.HEARTBEAT) kept.add(point(ts, f.lat(), f.lon(), f.acc(), 0, cad, mot));
            if (v == FixFilter.REJECT) rejected++;
        }
    }

    static Seg.P point(long ts, double lat, double lon, double acc, double spd, int cad, double mot) {
        Seg.P p = new Seg.P();
        p.ts = ts; p.lat = lat; p.lon = lon; p.acc = acc; p.spd = spd; p.cad = cad; p.mot = mot;
        return p;
    }

    static double length(List<Seg.P> pts) {
        double m = 0;
        for (int i = 1; i < pts.size(); i++) {
            m += Seg.dist(pts.get(i - 1).lat, pts.get(i - 1).lon, pts.get(i).lat, pts.get(i).lon);
        }
        return m;
    }

    static double segDist(List<Seg.P> pts) {
        List<Seg.P> copy = new ArrayList<>();
        for (Seg.P p : pts) copy.add(point(p.ts, p.lat, p.lon, p.acc, p.spd, p.cad, p.mot));
        double m = 0;
        for (Seg.S s : Seg.build(copy)) m += s.dist;
        return m;
    }

    static boolean failed = false;

    static void check(String name, boolean ok, Run r) {
        System.out.printf("%s %-22s points %d->%d, line %.0f->%.0f m, segments %.0f->%.0f m, map %.0f m, rejected %d%n",
                ok ? "OK  " : "FAIL", name, r.raw.size(), r.kept.size(), length(r.raw), length(r.kept),
                segDist(r.raw), segDist(r.kept), length(Seg.drawable(r.raw)), r.rejected);
        failed |= !ok;
    }

    public static void main(String[] a) {
        Random rnd = new Random(1);

        // Indoors: good fixes, coarse GPS (94..200 m) and 100 m network fixes, phone at rest.
        Run home = new Run();
        for (int i = 0; i < 960; i++) {
            double acc = i % 3 == 0 ? 94 + rnd.nextInt(100) : i % 7 == 0 ? 100 : 4 + rnd.nextInt(10);
            double spread = acc > 50 ? acc : 6;
            home.fix(30, rnd.nextGaussian() * spread, rnd.nextGaussian() * spread, acc, 0, 0, 0.01, i % 7 != 0);
        }
        check("home, 8 h", segDist(home.kept) < 100 && length(home.kept) < length(home.raw) / 10, home);

        // Walk: 1.4 m/s around a corner, good GPS every 15 s.
        Run walk = new Run();
        for (int i = 0; i <= 80; i++) {
            double m = i * 21;
            walk.fix(15, Math.min(m, 840), Math.max(0, m - 840), 8, 1.4, 100, 1.5, true);
        }
        check("walk 1680 m", Math.abs(length(walk.kept) - 1680) < 5, walk);

        // Drive with the phone in a mount: calm sensors.
        Run drive = new Run();
        for (int i = 0; i <= 60; i++) drive.fix(15, i * 210, 0, 10, 14, 0, 0.2, true);
        check("drive 12.6 km", Math.abs(length(drive.kept) - 12600) < 30, drive);

        // Train without GPS: only 100 m network fixes, calm sensors.
        Run train = new Run();
        for (int i = 0; i <= 60; i++) train.fix(60, i * 1000, 0, 100, 0, 0, 0.1, false);
        check("train, network only", length(train.kept) >= 50000, train);

        // Stay with sparse fixes remains one stay of the full duration.
        Run stay = new Run();
        for (int i = 0; i < 120; i++) stay.fix(30, rnd.nextGaussian() * 5, 0, 8, 0, 0, 0.0, true);
        List<Seg.S> segs = Seg.build(stay.kept);
        check("stay keeps duration", segs.size() == 1 && Seg.STILL.equals(segs.get(0).mode)
                && segs.get(0).durMs() >= 58 * 60000L, stay);

        if (failed) System.exit(1);
    }
}
