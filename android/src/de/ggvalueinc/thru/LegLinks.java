package de.ggvalueinc.thru;

import java.util.List;

/**
 * Verbindet manuell verknüpfte Wegabschnitte in der Tageskette.
 *
 * <p>Reine Rechnung ohne Android-Abhängigkeit, damit der Fall aus dem Protokoll am
 * Rechner nachgestellt werden kann. Die Verknüpfung speichert Startzeiten; die Kette
 * wird bei jedem Aufbau aus den Rohdaten neu gebildet. Dabei kann sich der Anfang
 * eines Wegs verschieben, etwa wenn ein Abschnitt später zusammengefasst wird.
 * Deshalb wird nicht nur auf {@code leg.start} geprüft, sondern auch auf die Starts
 * der enthaltenen Abschnitte und — als letzte Rettung — auf den Zeitraum des Wegs.
 */
public final class LegLinks {

    private LegLinks() { }

    /**
     * Wendet gespeicherte Paare auf die Kette an.
     *
     * <p>Lücken (Zeit ohne GPS) stehen nicht in der Kette, die Antwort hängt sie erst
     * danach an. Ihr Startzeitpunkt ist das Ende des Eintrags davor. Zeigt eine
     * Verknüpfung dorthin, wird die Lücke hier als leerer Weg eingesetzt und wie ein
     * Weg verschmolzen. Koordinaten spielen dabei keine Rolle.
     *
     * @param dayEnd Ende des Tages, begrenzt eine Lücke nach dem letzten Eintrag
     * @return Zahl der tatsächlich verschmolzenen Paare
     */
    public static int apply(List<Places.Item> chain, List<long[]> links, long dayEnd) {
        if (chain == null || links == null || links.isEmpty()) return 0;
        int merged = 0;
        for (long[] pair : links) {
            if (pair == null || pair.length < 2 || pair[0] == pair[1]) continue;
            int ia = findLeg(chain, pair[0]);
            int ib = findLeg(chain, pair[1]);
            int ga = ia < 0 ? findGap(chain, pair[0], dayEnd) : -1;
            int gb = ib < 0 ? findGap(chain, pair[1], dayEnd) : -1;
            // Erst wenn beide Seiten gefunden sind, wird eine Lücke eingesetzt.
            if ((ia < 0 && ga < 0) || (ib < 0 && gb < 0)) continue;
            if (ga >= 0 || gb >= 0) {
                // Von hinten einsetzen, damit die vordere Stelle gültig bleibt.
                if (Math.max(ga, gb) >= 0) insertGap(chain, Math.max(ga, gb), dayEnd);
                if (Math.min(ga, gb) >= 0) insertGap(chain, Math.min(ga, gb), dayEnd);
                ia = findLeg(chain, pair[0]);
                ib = findLeg(chain, pair[1]);
            }
            if (ia < 0 || ib < 0 || ia == ib) continue;
            merge(chain, Math.min(ia, ib), Math.max(ia, ib));
            merged++;
        }
        return merged;
    }

    /** Verschmilzt die Einträge {@code ia..ib}; Wege dazwischen zählen mit. */
    private static void merge(List<Places.Item> chain, int ia, int ib) {
        Places.Leg a = chain.get(ia).leg;
        a.end = chain.get(ib).leg.end;
        for (int k = ia + 1; k <= ib; k++) {
            Places.Leg b = chain.get(k).leg;
            if (chain.get(k).stop || b == null) continue;
            // Eine Lücke hat keine Art: sie kommt vom ersten Weg mit GPS.
            if (a.parts.isEmpty() && !b.parts.isEmpty()) {
                a.mode = b.mode;
                a.conf = b.conf;
                a.second = b.second;
            }
            a.dist += b.dist;
            if (a.steps >= 0 && b.steps >= 0) a.steps += b.steps;
            a.parts.addAll(b.parts);
        }
        for (int k = ib; k > ia; k--) chain.remove(k);
    }

    /** Index des Eintrags, hinter dem die bei {@code t} beginnende Lücke liegt, oder -1. */
    private static int findGap(List<Places.Item> chain, long t, long dayEnd) {
        for (int i = 0; i < chain.size(); i++) {
            if (end(chain.get(i)) != t) continue;
            long next = i + 1 < chain.size() ? start(chain.get(i + 1)) : dayEnd;
            if (next - t >= 1000) return i;
        }
        return -1;
    }

    private static void insertGap(List<Places.Item> chain, int after, long dayEnd) {
        Places.Item it = new Places.Item();
        it.leg = new Places.Leg();
        it.leg.start = end(chain.get(after));
        it.leg.end = after + 1 < chain.size() ? start(chain.get(after + 1)) : dayEnd;
        chain.add(after + 1, it);
    }

    private static long start(Places.Item it) { return it.stop ? it.at.start : it.leg.start; }

    private static long end(Places.Item it) { return it.stop ? it.at.end : it.leg.end; }

    /**
     * Sucht das Wegglied, zu dem eine gespeicherte Zeit gehört.
     *
     * <p>Zuerst zählt der exakte Weganfang, dann der Anfang eines enthaltenen
     * Abschnitts. Letzteres repariert Verknüpfungen aus älteren App-Versionen: deren
     * Oberfläche übergab den Anfang der angetippten Teilzeile, nicht den Anfang des
     * ganzen Wegs. Erst danach wird geprüft, ob die Zeit innerhalb eines Wegs liegt.
     */
    static int findLeg(List<Places.Item> chain, long t) {
        int containing = -1;
        for (int i = 0; i < chain.size(); i++) {
            Places.Item it = chain.get(i);
            if (it.stop || it.leg == null) continue;
            if (it.leg.start == t) return i;
            if (containing < 0 && it.leg.start < t && t < it.leg.end) containing = i;
        }
        for (int i = 0; i < chain.size(); i++) {
            Places.Item it = chain.get(i);
            if (it.stop || it.leg == null || it.leg.parts == null) continue;
            for (Seg.S p : it.leg.parts) {
                if (p != null && p.start == t) return i;
            }
        }
        return containing;
    }
}