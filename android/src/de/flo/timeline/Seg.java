package de.flo.timeline;

import java.util.ArrayList;
import java.util.List;

/**
 * Einordnung der Fortbewegung ohne Google: reine Rechnung auf Geschwindigkeit,
 * Schrittfrequenz und Körperbewegung. Keine Android-Abhängigkeit, damit prüfbar.
 */
public class Seg {

    public static final String STILL = "still";
    public static final String WALK = "walk";
    public static final String RUN = "run";
    public static final String BIKE = "bike";
    public static final String VEHICLE = "vehicle";
    public static final String UNKNOWN = "unknown";

    /** Ein Messpunkt, wie er in der Datenbank liegt. */
    public static class P {
        public long ts;          // Millisekunden
        public double lat, lon;
        public double acc;       // Genauigkeit in Metern, 0 wenn unbekannt
        public double spd;       // Geschwindigkeit in m/s, 0 wenn unbekannt
        public int cad;          // Schritte pro Minute im letzten Fenster
        public double mot;       // Bewegungsmaß aus dem Beschleunigungssensor
        public String mode;
    }

    /** Ein Abschnitt des Tages. */
    public static class S {
        public long start, end;
        public String mode;
        public double dist;
        public int n;

        public long durMs() { return end - start; }
    }

    /** Strecke, die über eine Abschnittsgrenze hinweg überbrückt wurde (Meter). */
    public static double bridged = 0;
    /** Strecke, die als unplausibel verworfen wurde (Meter). */
    public static double skipped = 0;

    private static final double EARTH = 6371000.0;

    public static double dist(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** Geschwindigkeit zwischen zwei Punkten, in m/s; 0 bei unbrauchbarem Zeitabstand. */
    public static double speedBetween(P a, P b) {
        long dt = b.ts - a.ts;
        if (dt <= 0) return 0;
        return dist(a.lat, a.lon, b.lat, b.lon) / (dt / 1000.0);
    }

    /** Ordnet einen einzelnen Punkt einer Fortbewegungsart zu. */
    public static String classify(double speed, int cad, double mot) {
        if (speed < 0.6 && cad < 25 && mot < 0.35) return STILL;
        if (cad >= 150) return RUN;
        if (cad >= 55) return WALK;
        if (speed >= 7.5) return VEHICLE;
        if (speed >= 1.8) return BIKE;
        if (speed < 0.6) return STILL;
        return UNKNOWN;
    }

    /**
     * Korrigiert die Art eines ganzen Abschnitts anhand seines Geschwindigkeitsprofils.
     *
     * <p>Die Punkt-für-Punkt-Entscheidung irrt bei Fahrten: im Stop-and-go pendelt die
     * Geschwindigkeit zwischen 5 und 8 m/s, die Mehrheit landet dann bei „Rad", obwohl die
     * Spitze 46 km/h erreicht. Ein Rad fährt im Mittel 3 bis 8 m/s und überschreitet 12 m/s
     * praktisch nie; ein Fahrzeug in der Stadt liegt im 90-Prozent-Wert über 8 m/s.</p>
     */
    private static void refineModes(List<S> segs, List<P> pts) {
        for (S s : segs) {
            if (STILL.equals(s.mode) || WALK.equals(s.mode) || RUN.equals(s.mode)) continue;
            List<Double> v = new ArrayList<>();
            double max = 0;
            for (P p : pts) {
                if (p.ts < s.start || p.ts > s.end) continue;
                if (p.spd > 0.2) { v.add(p.spd); if (p.spd > max) max = p.spd; }
            }
            if (v.size() < 3) continue;
            java.util.Collections.sort(v);
            double p90 = v.get(Math.min(v.size() - 1, (int) Math.ceil(v.size() * 0.9) - 1));
            if (BIKE.equals(s.mode) && (p90 >= 8.0 || max >= 12.0)) {
                s.mode = VEHICLE;
            } else if (VEHICLE.equals(s.mode) && p90 <= 4.0 && max < 8.0) {
                s.mode = BIKE;
            }
        }
    }

    /** Baut aus Rohpunkten die Abschnitte eines Tages. */
    public static List<S> build(List<P> raw) {
        bridged = 0;
        skipped = 0;
        List<P> pts = new ArrayList<>();
        P prevKept = null;
        for (P p : raw) {
            if (p.acc > 80) continue;                       // Funkloch mit Riesenfehler
            if (prevKept != null && p.ts - prevKept.ts < 500) continue; // Dubletten
            double geo = prevKept != null ? speedBetween(prevKept, p) : 0;
            if (prevKept != null && geo > 70 && p.ts - prevKept.ts <= 120000) {
                continue;      // in zwei Minuten quer durch den Landkreis: Ausreißer
            }                  // bei langer Lücke ist hohe Geschwindigkeit dagegen normal
            double sp = p.spd > 0 && p.spd < 70 ? p.spd : geo;
            p.mode = classify(sp, p.cad, p.mot);
            p.spd = sp;
            pts.add(p);
            prevKept = p;
        }
        if (pts.size() < 2) return new ArrayList<>();

        // Mehrheitsfilter über fünf Punkte gegen Flackern an Schwellen
        String[] smooth = new String[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            int from = Math.max(0, i - 2), to = Math.min(pts.size() - 1, i + 2);
            String best = pts.get(i).mode;
            int bestCount = -1;
            for (int j = from; j <= to; j++) {
                int c = 0;
                for (int k = from; k <= to; k++) if (pts.get(k).mode.equals(pts.get(j).mode)) c++;
                if (c > bestCount) { bestCount = c; best = pts.get(j).mode; }
            }
            smooth[i] = best;
        }
        for (int i = 0; i < pts.size(); i++) pts.get(i).mode = smooth[i];

        List<S> out = new ArrayList<>();
        S cur = null;
        P prev = null;        // Vorgänger innerhalb des Abschnitts
        P prevAny = null;     // Vorgänger über Abschnittsgrenzen hinweg
        for (P p : pts) {
            boolean join = cur != null && cur.mode.equals(p.mode) && (p.ts - cur.end) <= 240000;
            if (!join) {
                cur = new S();
                cur.start = p.ts;
                cur.end = p.ts;
                cur.mode = p.mode;
                cur.dist = 0;
                cur.n = 0;
                out.add(cur);
                // Die Strecke bis hierher darf nicht verschwinden: ohne diesen Schritt
                // geht bei jedem Wechsel und jeder Lücke die halbe Fahrt verloren.
                if (prevAny != null) {
                    double d = dist(prevAny.lat, prevAny.lon, p.lat, p.lon);
                    double dt = (p.ts - prevAny.ts) / 1000.0;
                    double v = dt > 0 ? d / dt : 0;
                    if (dt > 60 && dt <= 900 && v <= 45) {
                        // Echte Lücke: die Strecke dazwischen ist gefahren worden, nicht verloren.
                        // Sie gehört zum vorigen Abschnitt, außer der war Stehen.
                        S before = out.size() >= 2 ? out.get(out.size() - 2) : null;
                        if (before != null && !STILL.equals(before.mode)) before.dist += d;
                        else cur.dist += d;
                        bridged += d;
                    } else if (dt > 60) {
                        skipped += d;
                    }
                }
                prev = null;      // kein Sprung aus dem vorigen Abschnitt übernehmen
            }
            if (prev != null) cur.dist += dist(prev.lat, prev.lon, p.lat, p.lon);
            cur.end = p.ts;
            cur.n++;
            prev = p;
            prevAny = p;
        }

        refineModes(out, pts);

        // Kurze Abschnitte (< 90 s) gehen im vorherigen auf, sie sind meist Fehlgriffe
        List<S> merged = new ArrayList<>();
        for (S s : out) {
            if (!merged.isEmpty() && s.durMs() < 90000) {
                S last = merged.get(merged.size() - 1);
                last.end = s.end;
                last.dist += s.dist;
                last.n += s.n;
            } else {
                merged.add(s);
            }
        }
        return merged;
    }
}
