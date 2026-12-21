package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.List;

/**
 * Aufenthalte über den Radius statt über die Geschwindigkeit (16.12., Feature 1).
 *
 * <p>Die alte Erkennung leitete „Stehen" aus der Geschwindigkeit je Punkt ab. Das scheitert
 * drinnen zweimal: grobe Fixes (Güte 90–150 m) wurden vorher verworfen, und Netzfixes haben
 * keine Geschwindigkeit — aus ihrem Springen wird eine Schein-Geschwindigkeit, und ein
 * ruhiges Handy „fährt Rad". Hier zählt nur, ob die Punkte beieinander bleiben: alle Punkte
 * innerhalb eines Radius um den gewichteten Mittelpunkt, mindestens {@link #MIN_STAY_MS}
 * lang, bilden einen Aufenthalt. Der Radius wächst mit der Ungenauigkeit der Punkte.</p>
 *
 * <p>Keine Android-Abhängigkeit, damit am Rechner prüfbar.</p>
 */
public final class Stays {

    private Stays() { }

    /** Kürzester Aufenthalt. */
    public static final long MIN_STAY_MS = 3 * 60 * 1000L;
    /** Längste Funkstille, über die ein Aufenthalt am selben Ort fortgesetzt wird. */
    public static final long MAX_SILENCE_MS = 3 * 3600 * 1000L;
    /** Punkte, die noch gröber sind, taugen nicht einmal für einen Aufenthalt. */
    public static final double MAX_ACC = 500;
    /** Ein GPS-Fix mit dieser Güte und Geschwindigkeit ist Bewegung, kein Aufenthalt. */
    static final double MOVING_ACC = 30, MOVING_SPD = 1.2;
    /** So viele Punkte hintereinander außerhalb beenden den Aufenthalt. */
    static final int OUTSIDE_TO_LEAVE = 2;

    public static class Stay {
        public long start, end;
        public double lat, lon;
        public int n;
        double wSum, accSum;

        public long durMs() { return end - start; }
        double meanAcc() { return n == 0 ? 0 : accSum / n; }

        void add(Seg.P p) {
            double w = weight(p.acc);
            lat = (lat * wSum + p.lat * w) / (wSum + w);
            lon = (lon * wSum + p.lon * w) / (wSum + w);
            wSum += w;
            accSum += accOf(p);
            n++;
            if (n == 1) start = p.ts;
            end = p.ts;
        }

        public boolean contains(long ts) { return ts >= start && ts <= end; }
    }

    static double accOf(Seg.P p) { return p.acc > 0 ? p.acc : 20; }

    /** Gewicht eines Punktes für den Mittelpunkt: ein 5-m-Fix zählt viel mehr als ein 100-m-Fix. */
    public static double weight(double acc) {
        double a = Math.max(acc > 0 ? acc : 20, 5);
        return 1.0 / (a * a);
    }

    /** Wie weit darf ein Punkt vom Mittelpunkt liegen, um noch dazuzugehören?
     *  Flo, 21.12.: engerer Klemmbereich — mindestens 20, höchstens 50 Meter. */
    static double radius(Seg.P p, Stay s) {
        double r = 1.2 * accOf(p) + 0.5 * s.meanAcc() + 30;
        return Math.max(20, Math.min(50, r));
    }

    static boolean moving(Seg.P p) {
        return p.acc > 0 && p.acc <= MOVING_ACC && p.spd >= MOVING_SPD;
    }

    /** Aufenthalte in zeitlich sortierten Punkten. */
    public static List<Stay> detect(List<Seg.P> pts) {
        List<Stay> out = new ArrayList<>();
        Stay cur = null;
        int outside = 0;
        int firstOutside = -1;
        for (int i = 0; i < pts.size(); i++) {
            Seg.P p = pts.get(i);
            if (accOf(p) > MAX_ACC) continue;
            if (cur == null || p.ts - cur.end > MAX_SILENCE_MS) {
                if (cur != null) emit(out, cur);
                cur = null;
                outside = 0;
                // Ein Punkt in voller Fahrt kann keinen Aufenthalt beginnen.
                if (moving(p)) continue;
                cur = new Stay();
                cur.add(p);
                continue;
            }
            double d = Seg.dist(cur.lat, cur.lon, p.lat, p.lon);
            double r = radius(p, cur);
            boolean inside = !moving(p) && d <= r;
            // Schritte und klar vom Mittelpunkt weg: das ist Gehen, nicht Herumlaufen im Haus.
            if (inside && p.cad >= 55 && d > 0.5 * r) inside = false;
            if (inside) {
                cur.add(p);
                outside = 0;
                continue;
            }
            if (outside == 0) firstOutside = i;
            outside++;
            if (outside >= OUTSIDE_TO_LEAVE) {
                emit(out, cur);
                // Neu ansetzen beim ersten Punkt draußen: er kann der Beginn des nächsten Orts sein.
                cur = null;
                outside = 0;
                i = firstOutside - 1;
            }
        }
        if (cur != null) emit(out, cur);
        return out;
    }

    private static void emit(List<Stay> out, Stay s) {
        if (s.n >= 2 && s.durMs() >= MIN_STAY_MS) out.add(s);
    }
}
