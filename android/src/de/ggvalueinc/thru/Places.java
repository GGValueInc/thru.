package de.ggvalueinc.thru;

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
        public int visits = 1;       // wie viele Besuche hier zusammengefasst sind
        public double spread;        // größter Abstand eines Punktes zum Mittelpunkt (Meter)

        public long durMs() { return end - start; }
    }

    /** Ein Weg zwischen zwei Aufenthalten. */
    public static class Leg {
        public long start, end;
        public String mode;          // überwiegende Art
        public double dist;          // Meter
        public long steps = -1;
        /** Wie sicher die angezeigte Art ist (0..1), aus dem Profilvergleich. */
        public double conf;
        /** Zweitbeste Art, falls zwei Profile fast gleichauf liegen. */
        public String second;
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
    public static final long MIN_STAY_MS = 3 * 60 * 1000L;
    /** Zwei Aufenthalte näher als das gelten als derselbe Ort. */
    public static final double SAME_PLACE_M = 50;
    /** Points further apart than this give no usable centre to look up a name. */
    static final double MAX_SPREAD_M = 120;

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
                // Konfidenz des Teils, der die Art bestimmt — nicht der Durchschnitt, weil
                // ein kurzes unsicheres Stueck eine klare Fahrt nicht herunterziehen soll.
                Seg.S lead = leadPart(open.parts);
                open.conf = lead == null ? 0 : lead.conf;
                open.second = lead == null ? null : lead.second;
            }
        }
        if (open != null && open.dist >= 40) out.add(item(open));

        // Wege an den Rändern tragen keinen Ort: sie fliegen raus, wenn sie nichts wiegen
        return out;
    }

    /**
     * Fasst aufeinanderfolgende Aufenthalte am selben Ort zusammen, solange dazwischen
     * nur ein Zucken liegt. Flos Fall: fünfmal „Home" hintereinander, weil die Ortung im
     * Haus pendelt und zwischen zwei Besuchen kleine Wege erfindet. Ein echter Weg
     * (über 250 Meter oder länger als eine Viertelstunde) trennt die Aufenthalte weiterhin.
     */
    public static void mergeSamePlace(List<Item> chain) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i + 2 < chain.size(); i++) {
                Item a = chain.get(i), b = chain.get(i + 1), c = chain.get(i + 2);
                if (!a.stop || b.stop || !c.stop) continue;
                String na = a.at.name, nc = c.at.name;
                if (na == null || nc == null || na.isEmpty() || !na.equals(nc)) continue;
                if (b.leg.dist > 250 || b.leg.durMs() > 15 * 60 * 1000L) continue;
                a.at.end = c.at.end;
                a.at.n += c.at.n;
                a.at.visits += c.at.visits;
                chain.remove(i + 2);
                chain.remove(i + 1);
                changed = true;
                break;
            }
        }
    }

    /** Name of a stay nobody and nothing has named. */
    static final String UNKNOWN = "Unknown place";
    /** Kind of a stay named after a station; the name is worked out each time, never stored. */
    static final String STATION = "station";

    /**
     * Longest stay that takes the name of a station. Whoever lives or works next to a stop
     * stays for hours and is not at the stop; waiting for a bus or train seldom takes longer.
     */
    static final long STATION_STAY_MS = 30 * 60_000L;

    /**
     * Gives stays without a name the name of the closest station within
     * {@link #SAME_PLACE_M}, up to {@link #STATION_STAY_MS}. Whoever got on or off a transit
     * ride there was at the station, so its name then goes before one from the map package,
     * but never before one from the user. Runs last: the name must not decide which stays are merged.
     * Changes between two rides are part of the way and no stay, so they get none.
     */
    static void nameAtStations(List<Item> chain, Stations stations) {
        for (int i = 0; i < chain.size(); i++) {
            Item it = chain.get(i);
            if (!it.stop || "own".equals(it.at.kind) || it.at.spread > MAX_SPREAD_M
                    || it.at.durMs() > STATION_STAY_MS) continue;
            Stations.Hit best = null;
            for (Stations.Hit h : stations.near(it.at.lat, it.at.lon, SAME_PLACE_M).values()) {
                if (best == null || h.dist < best.dist) best = h;
            }
            if (best == null || best.place.name.isEmpty()) continue;
            if (!UNKNOWN.equals(it.at.name) && !(i > 0 && rides(chain.get(i - 1), best.place))
                    && !(i + 1 < chain.size() && rides(chain.get(i + 1), best.place))) continue;
            it.at.name = best.place.name;
            it.at.kind = STATION;
        }
    }

    /** Whether a transit ride of this leg starts or ends at the station. */
    private static boolean rides(Item it, Stations.Place at) {
        if (it.stop) return false;
        for (Seg.S s : it.leg.parts) {
            if (Seg.TRANSIT.equals(s.mode) && (s.from != null && s.from.place == at || s.to != null && s.to.place == at)) return true;
        }
        return false;
    }

    private static Item item(Stop s) { Item i = new Item(); i.stop = true; i.at = s; return i; }
    private static Item item(Leg l)  { Item i = new Item(); i.stop = false; i.leg = l; return i; }

    /** Die Art mit der größten Strecke im Weg. */
    /** Der Abschnitt, der die Art bestimmt: der mit der groessten Strecke. */
    private static Seg.S leadPart(List<Seg.S> parts) {
        Seg.S best = null;
        for (Seg.S p : parts) if (best == null || weight(p) > weight(best)) best = p;
        return best;
    }

    private static String dominant(List<Seg.S> parts) {
        String best = Seg.UNKNOWN;
        double bestDist = -1;
        for (Seg.S p : parts) {
            if (weight(p) > bestDist) { bestDist = weight(p); best = p.mode; }
        }
        return best;
    }

    /** A short halt adds its metres to the leg but never decides what kind of leg it is. */
    static double weight(Seg.S p) {
        return Seg.STILL.equals(p.mode) ? 0 : p.dist;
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
        for (Seg.P p : pts) {
            if (p.ts < s.start || p.ts > s.end) continue;
            double d = Seg.dist(st.lat, st.lon, p.lat, p.lon);
            if (d > st.spread) st.spread = d;
        }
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
