import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.List;

/**
 * Nachbau des Falls aus dem Protokoll: die Ortung liefert nur alle zwei Minuten einen Punkt.
 * Die Fahrt ist 6 km lang; gemessen werden muss sie trotzdem.
 */
public class SegGapTest {

    static final double LAT = 48.45, LON = 12.35;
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
        System.out.println(fails == 0 ? "ERGEBNIS: Fahrstrecke stimmt" : "ERGEBNIS: " + fails + " Fehler");
        if (fails > 0) System.exit(1);
    }
}
