import de.flo.timeline.Seg;

import java.util.ArrayList;
import java.util.List;

/** Prüft die Einordnung ohne Telefon: synthetischer Tagesverlauf mit bekannten Sollwerten. */
public class SegTest {

    static final double LAT = 48.45, LON = 12.35;
    static final double M_PER_DEG = 111320.0;

    static double traveled = 0;   // Position läuft über die Beine hinweg weiter

    static void leg(List<Seg.P> out, long tStart, int seconds, double speed, int cad, double mot) {
        long t = tStart;
        double dist = traveled;
        for (int s = 0; s <= seconds; s += 5) {
            Seg.P p = new Seg.P();
            p.ts = t;
            p.acc = 6;
            p.spd = speed;
            p.cad = cad;
            p.mot = mot;
            p.lat = LAT + (dist / M_PER_DEG);
            p.lon = LON;
            out.add(p);
            t += 5000;
            dist += speed * 5;
        }
        traveled = dist;
    }

    public static void main(String[] a) {
        List<Seg.P> pts = new ArrayList<>();
        long t0 = 1700000000000L;
        leg(pts, t0,                600, 0.0,   0, 0.05);   // 10 min stehen
        leg(pts, t0 + 660000,       600, 1.4, 110, 1.20);   // 10 min gehen  -> 840 m
        leg(pts, t0 + 1320000,      300, 12.0,  0, 0.35);   //  5 min fahren -> 3600 m
        leg(pts, t0 + 1650000,      300, 4.5,   0, 1.05);   //  5 min Rad    -> 1350 m
        leg(pts, t0 + 1980000,      300, 0.0,   0, 0.05);   //  5 min stehen

        // ein Ausreißer mit 150 m Genauigkeit, muss verworfen werden
        Seg.P bad = new Seg.P();
        bad.ts = t0 + 900000; bad.lat = LAT + 3; bad.lon = LON; bad.acc = 150; bad.spd = 0; bad.cad = 0; bad.mot = 0;
        pts.add(bad);

        List<Seg.S> segs = Seg.build(pts);
        System.out.println("Abschnitte: " + segs.size());
        int fails = 0;
        for (Seg.S s : segs) {
            System.out.printf("  %-8s %5.0f s  %7.0f m  (%d Punkte)  von %s bis %s%n",
                    s.mode, s.durMs() / 1000.0, s.dist, s.n,
                    new java.util.Date(s.start), new java.util.Date(s.end));
        }

        String[] want = {Seg.STILL, Seg.WALK, Seg.VEHICLE, Seg.BIKE, Seg.STILL};
        if (segs.size() != want.length) {
            System.out.println("FEHLER: erwartet " + want.length + " Abschnitte");
            fails++;
        } else {
            for (int i = 0; i < want.length; i++) {
                if (!want[i].equals(segs.get(i).mode)) {
                    System.out.println("FEHLER: Abschnitt " + i + " ist " + segs.get(i).mode + ", erwartet " + want[i]);
                    fails++;
                }
            }
        }

        double walk = segs.stream().filter(s -> Seg.WALK.equals(s.mode)).mapToDouble(s -> s.dist).sum();
        double bike = segs.stream().filter(s -> Seg.BIKE.equals(s.mode)).mapToDouble(s -> s.dist).sum();
        double car = segs.stream().filter(s -> Seg.VEHICLE.equals(s.mode)).mapToDouble(s -> s.dist).sum();
        System.out.printf("Summen: gehen %.0f m (Soll 840), rad %.0f m (Soll 1350), fahren %.0f m (Soll 3600)%n",
                walk, bike, car);
        if (Math.abs(walk - 840) > 60) { System.out.println("FEHLER: Gehstrecke weicht ab"); fails++; }
        if (Math.abs(bike - 1350) > 60) { System.out.println("FEHLER: Radstrecke weicht ab"); fails++; }
        if (Math.abs(car - 3600) > 60) { System.out.println("FEHLER: Fahrstrecke weicht ab"); fails++; }

        // Klassifikations-Einzelfälle
        check("stehen",  Seg.STILL,   Seg.classify(0.1, 0, 0.05), fails);
        check("gehen",   Seg.WALK,    Seg.classify(1.4, 110, 1.2), fails);
        check("laufen",  Seg.RUN,     Seg.classify(3.1, 165, 2.4), fails);
        check("rad",     Seg.BIKE,    Seg.classify(4.5, 0, 1.0), fails);
        check("auto",    Seg.VEHICLE, Seg.classify(12.0, 0, 0.35), fails);

        System.out.println(fails == 0 ? "ERGEBNIS: alle Prüfungen bestanden" : "ERGEBNIS: " + fails + " Fehler");
        if (fails > 0) System.exit(1);
    }

    static void check(String name, String want, String got, int fails) {
        if (!want.equals(got)) System.out.println("FEHLER: " + name + " -> " + got + ", erwartet " + want);
    }
}
