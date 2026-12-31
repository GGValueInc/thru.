import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.List;

/**
 * Nachbau des Falls aus dem Protokoll: die Ortung liefert nur alle zwei Minuten einen Punkt.
 * Die Fahrt ist 6 km lang; gemessen werden muss sie trotzdem.
 */
public class SegGapTest {

    static final double LAT = 49.45, LON = 11.05;
    static final double M_PER_DEG = 111320.0;

    static Seg.P p(long ts, double meters, double speed, int cad, double mot) {
        Seg.P q = new Seg.P();
        q.ts = ts;
        q.acc = 12;
        q.spd = speed;
        q.cad = cad;
        q.mot = mot;
        q.lat = LAT + (meters / M_PER_DEG);
        q.lon = LON;
        return q;
    }

    public static void main(String[] a) {
        List<Seg.P> pts = new ArrayList<>();
        long t0 = 1700000000000L;

        // 5 Minuten stehen, dichte Punkte (wie zu Hause)
        for (int s = 0; s <= 300; s += 5) pts.add(p(t0 + s * 1000L, 0, 0, 0, 0.05));

        // Fahrt über 6 km, aber nur ein Punkt alle 120 s (so wie im echten Protokoll)
        long tDrive = t0 + 300000L;
        double[] km = {0, 2000, 4000, 6000};
        for (int i = 0; i < km.length; i++) {
            pts.add(p(tDrive + i * 120000L, km[i], 16.6, 0, 0.4));
        }

        // danach 5 Minuten stehen
        long tEnd = tDrive + 360000L;
        for (int s = 5; s <= 300; s += 5) pts.add(p(tEnd + s * 1000L, 6000, 0, 0, 0.05));

        List<Seg.S> segs = Seg.build(pts);
        double car = 0, other = 0;
        for (Seg.S s : segs) {
            if (Seg.DRIVE.equals(s.mode)) car += s.dist; else other += s.dist;
            System.out.printf("  %-8s %6.0f s  %7.0f m  (%d Punkte)%n", s.mode, s.durMs() / 1000.0, s.dist, s.n);
        }
        System.out.printf("Fahrstrecke: %.0f m (Soll 6000, Toleranz 300)%n", car);
        System.out.printf("ueberbrueckt: %.0f m | verworfen: %.0f m%n", Seg.bridged, Seg.skipped);

        int fails = 0;
        if (Math.abs(car - 6000) > 300) { System.out.println("FEHLER: Fahrstrecke " + Math.round(car) + " statt 6000 m"); fails++; }
        fails += gapModes();
        fails += fixEnds();
        System.out.println(fails == 0 ? "ERGEBNIS: Fahrstrecke stimmt" : "ERGEBNIS: " + fails + " Fehler");
        if (fails > 0) System.exit(1);
    }

    /** A mode set by hand on a "no GPS" row has to reach the map line across that gap. */
    static int gapModes() {
        List<Seg.S> segs = new ArrayList<>();
        segs.add(seg(0, 1000, Seg.STILL));
        segs.add(seg(5000, 6000, Seg.WALK));      // gap 1000-5000 before it
        segs.add(seg(6010, 7000, Seg.STILL));     // ordinary change of mode, no gap row
        List<String[]> gap = new ArrayList<>(), leg = new ArrayList<>();
        gap.add(new String[]{"1000", "5000", Seg.DRIVE, Seg.UNKNOWN});
        leg.add(new String[]{"5000", "6000", Seg.CYCLE, Seg.WALK});
        return expect("across the gap", Seg.DRIVE, Seg.gapMode(segs, gap, 0, 5000))
                + expect("end point thinned out", Seg.DRIVE, Seg.gapMode(segs, gap, 500, 5400))
                + expect("behind the gap", null, Seg.gapMode(segs, gap, 5000, 5500))
                + expect("next change of mode", null, Seg.gapMode(segs, gap, 6000, 6010))
                + expect("fix on the leg, before it", null, Seg.gapMode(segs, leg, 0, 5000))
                + expect("fix on the leg, after it", null, Seg.gapMode(segs, leg, 6000, 6010))
                + expect("no fixes", null, Seg.gapMode(segs, new ArrayList<>(), 0, 5000));
    }

    /** A correction of the last gap, shown until midnight, must not reach what is recorded later. */
    static int fixEnds() {
        long midnight = 86400000;
        List<Seg.S> segs = new ArrayList<>();
        segs.add(seg(0, 1000, Seg.WALK));
        segs.add(seg(5000, 6000, Seg.DRIVE));     // recorded after the correction at 1000
        List<String[]> mark = new ArrayList<>();
        mark.add(new String[]{"1000", "1001", Seg.WALK, Seg.UNKNOWN});
        return expect("nothing recorded in the gap", "1001", "" + Seg.fixEnd(1000, midnight, 1000))
                + expect("ends at the last point", "4000", "" + Seg.fixEnd(1000, midnight, 4000))
                + expect("a closed range stays", "5000", "" + Seg.fixEnd(1000, 5000, 9000))
                + expect("a mark is no section", "true false", Seg.marksGap(1000, 1001) + " " + Seg.marksGap(1000, 4000))
                + expect("the mark colors its gap", Seg.WALK, Seg.gapMode(segs, mark, 1000, 5000))
                + expect("and not the way after it", null, Seg.gapMode(segs, mark, 5000, 5500));
    }

    static Seg.S seg(long start, long end, String mode) {
        Seg.S s = new Seg.S();
        s.start = start;
        s.end = end;
        s.mode = mode;
        return s;
    }

    static int expect(String what, String want, String got) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok      " : "FEHLER  ") + "gap mode, " + what + ": " + got);
        return ok ? 0 : 1;
    }
}
