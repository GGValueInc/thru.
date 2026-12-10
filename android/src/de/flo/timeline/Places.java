package de.flo.timeline;

import java.util.ArrayList;
import java.util.List;

/**
 * Baut aus den Abschnitten eines Tages eine Kette aus Aufenthalten (Orten) und Wegen.
 * Reine Rechnung ohne Android-Abhängigkeit, damit sie sich am Rechner prüfen lässt.
 */
public class Places {

    /** Ein Aufenthalt an einem Ort. */
    public static class Stop {
        public long start, end;
        public double lat, lon;      // Mittelpunkt aller Punkte des Aufenthalts
        public int n;                // Anzahl Messpunkte
        public String name;          // Name aus dem Ortsverzeichnis, sonst leer
        public String kind;          // shop, amenity, … (leer, wenn unbekannt)
        public long steps = -1;      // Schritte während des Aufenthalts, -1 = unbekannt

        public long durMs() { return end - start; }
    }

    /** Ein Weg zwischen zwei Aufenthalten. */
    public static class Leg {
        public long start, end;
        public String mode;          // überwiegende Art
        public double dist;          // Meter
        public long steps = -1;
        public List<Seg.S> parts = new ArrayList<>();   // die Abschnitte im Inneren

        public long durMs() { return end - start; }
    }

    /** Ein Glied der Kette: entweder Ort oder Weg. */
    public static class Item {
        public boolean stop;
        public Stop at;
        public Leg leg;
    }

    /** Kürzester Aufenthalt, der als Ort zählt. */
    public static final long MIN_STAY_MS = 8 * 60 * 1000L;
    /** Zwei Aufenthalte näher als das gelten als derselbe Ort. */
    public static final double SAME_PLACE_M = 50;

    /**
     * @param segs Abschnitte aus {@link Seg#build}
     * @param pts  Rohpunkte desselben Tages (für den Mittelpunkt eines Aufenthalts)
     */
    public static List<Item> build(List<Seg.S> segs, List<Seg.P> pts) {
        List<Item> out = new ArrayList<>();
        if (segs == null || segs.isEmpty()) return out;

        Leg open = null;      // Weg, der noch keinen Abschluss gefunden hat
        for (Seg.S s : segs) {
            boolean isStay = Seg.STILL.equals(s.mode) && s.durMs() >= MIN_STAY_MS;
            if (isStay) {
                Stop st = makeStop(s, pts);
                if (st == null) continue;
                // Kurze Wege ohne echte Strecke sind nur ein Zucken vor dem Ort
                if (open != null && open.dist < 40 && open.durMs() < 120000) open = null;
                if (open != null) {
                    out.add(item(open));
                    open = null;
                }
                Item last = out.isEmpty() ? null : out.get(out.size() - 1);
                if (last != null && last.stop && Seg.dist(last.at.lat, last.at.lon, st.lat, st.lon) < SAME_PLACE_M) {
                    // Derselbe Ort, kurze Unterbrechung: zusammenfassen
                    last.at.end = st.end;
                    last.at.n += st.n;
                    last.at.lat = (last.at.lat + st.lat) / 2;
                    last.at.lon = (last.at.lon + st.lon) / 2;
                } else {
                    out.add(item(st));
                }
            } else {
                if (open == null) {
                    open = new Leg();
                    open.start = s.start;
                    open.mode = s.mode;
                }
                open.end = s.end;
                open.dist += s.dist;
                open.parts.add(s);
                open.mode = dominant(open.parts);
            }
        }
        if (open != null && open.dist >= 40) out.add(item(open));

        // Wege an den Rändern tragen keinen Ort: sie fliegen raus, wenn sie nichts wiegen
        return out;
    }

    private static Item item(Stop s) { Item i = new Item(); i.stop = true; i.at = s; return i; }
    private static Item item(Leg l)  { Item i = new Item(); i.stop = false; i.leg = l; return i; }

    /** Die Art mit der größten Strecke im Weg. */
    private static String dominant(List<Seg.S> parts) {
        String best = Seg.UNKNOWN;
        double bestDist = -1;
        for (Seg.S p : parts) {
            if (p.dist > bestDist) { bestDist = p.dist; best = p.mode; }
        }
        return best;
    }

    private static Stop makeStop(Seg.S s, List<Seg.P> pts) {
        double lat = 0, lon = 0;
        int n = 0;
        for (Seg.P p : pts) {
            if (p.ts < s.start || p.ts > s.end) continue;
            lat += p.lat; lon += p.lon; n++;
        }
        if (n == 0) return null;
        Stop st = new Stop();
        st.start = s.start;
        st.end = s.end;
        st.lat = lat / n;
        st.lon = lon / n;
        st.n = n;
        return st;
    }

    /** Nächster Eintrag im Ortsverzeichnis innerhalb von {@code max} Metern. */
    public static Place nearest(List<Place> places, double lat, double lon, double max) {
        Place best = null;
        double bestD = max;
        for (Place p : places) {
            double d = Seg.dist(lat, lon, p.lat, p.lon);
            if (d < bestD) { bestD = d; best = p; }
        }
        return best;
    }

    /** Ein Eintrag des Ortsverzeichnisses (aus einem Datenpaket). */
    public static class Place {
        public double lat, lon;
        public String name;
        public String kind;
    }
}
