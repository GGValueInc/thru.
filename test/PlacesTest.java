import de.ggvalueinc.thru.Places;
import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.List;

/**
 * Nachbau eines Tages: zu Hause, zu Fuß zum Baumarkt, dort, mit dem Auto zurück,
 * zu Hause. Prüft, ob die Kette aus Orten und Wegen stimmt.
 */
public class PlacesTest {

    static final double HOME_LAT = 48.4500, HOME_LON = 12.3500;
    static final double SHOP_LAT = 48.4600, SHOP_LON = 12.3600;

    static List<Seg.P> pts = new ArrayList<>();
    static long t = 1765360800000L;   // 10.12.2026, 08:00 UTC+1

    static void add(double lat, double lon, double spd, int cad, double mot, int seconds) {
        for (int i = 0; i < seconds; i += 30) {
            Seg.P p = new Seg.P();
            p.ts = t;
            p.lat = lat;
            p.lon = lon;
            p.acc = 5;
            p.spd = spd;
            p.cad = cad;
            p.mot = mot;
            pts.add(p);
            t += 30000;
        }
    }

    /** Bewegung entlang einer geraden Linie in Schritten von etwa 30 Sekunden. */
    static void move(double fromLat, double fromLon, double toLat, double toLon,
                     double spd, int cad, int seconds) {
        int steps = seconds / 30;
        for (int i = 1; i <= steps; i++) {
            double f = (double) i / steps;
            Seg.P p = new Seg.P();
            p.ts = t;
            p.lat = fromLat + (toLat - fromLat) * f;
            p.lon = fromLon + (toLon - fromLon) * f;
            p.acc = 5;
            p.spd = spd;
            p.cad = cad;
            p.mot = 0.9;
            pts.add(p);
            t += 30000;
        }
    }

    public static void main(String[] args) {
        // 5 Stunden zu Hause
        add(HOME_LAT, HOME_LON, 0, 0, 0.05, 5 * 3600);
        // 15 Minuten zu Fuß zum Baumarkt
        move(HOME_LAT, HOME_LON, SHOP_LAT, SHOP_LON, 1.4, 105, 15 * 60);
        // 35 Minuten im Baumarkt
        add(SHOP_LAT, SHOP_LON, 0, 0, 0.08, 35 * 60);
        // 8 Minuten mit dem Auto zurück
        move(SHOP_LAT, SHOP_LON, HOME_LAT, HOME_LON, 14.0, 0, 8 * 60);
        // 2 Stunden zu Hause
        add(HOME_LAT, HOME_LON, 0, 0, 0.04, 2 * 3600);

        List<Seg.S> segs = Seg.build(pts);
        System.out.println("Abschnitte: " + segs.size());
        for (Seg.S s : segs) {
            System.out.printf("  %-8s %5.1f min  %6.0f m%n", s.mode, s.durMs() / 60000.0, s.dist);
        }

        List<Places.Item> chain = Places.build(segs, pts);
        System.out.println("Kette: " + chain.size());
        int stops = 0, legs = 0;
        double legDist = 0;
        for (Places.Item it : chain) {
            if (it.stop) {
                stops++;
                System.out.printf("  ORT   %5.1f min  (%.4f, %.4f)  Punkte %d%n",
                        it.at.durMs() / 60000.0, it.at.lat, it.at.lon, it.at.n);
            } else {
                legs++;
                legDist += it.leg.dist;
                System.out.printf("  WEG   %-8s %5.1f min  %6.0f m  Teile %d%n",
                        it.leg.mode, it.leg.durMs() / 60000.0, it.leg.dist, it.leg.parts.size());
            }
        }

        boolean ok = true;
        if (stops != 3) { System.out.println("FEHLER: " + stops + " Orte statt 3"); ok = false; }
        if (legs != 2) { System.out.println("FEHLER: " + legs + " Wege statt 2"); ok = false; }
        double sollte = 2 * Seg.dist(HOME_LAT, HOME_LON, SHOP_LAT, SHOP_LON);
        if (legDist < sollte * 0.9 || legDist > sollte * 1.1) {
            System.out.println("FEHLER: Wege zusammen " + Math.round(legDist)
                    + " m, erwartet etwa " + Math.round(sollte));
            ok = false;
        }
        if (!chain.isEmpty() && !chain.get(0).stop) {
            System.out.println("FEHLER: Tag beginnt nicht mit einem Ort");
            ok = false;
        }
        System.out.println(ok ? "OK" : "FEHLER GEFUNDEN");
    }
}
