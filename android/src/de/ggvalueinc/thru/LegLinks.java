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
     * @return Zahl der tatsächlich verschmolzenen Paare
     */
    public static int apply(List<Places.Item> chain, List<long[]> links) {
        if (chain == null || links == null || links.isEmpty()) return 0;
        int merged = 0;
        for (long[] pair : links) {
            if (pair == null || pair.length < 2) continue;
            int ia = findLeg(chain, pair[0]);
            int ib = findLeg(chain, pair[1]);
            if (ia < 0 || ib < 0 || ia == ib) continue;
            if (ia > ib) { int t = ia; ia = ib; ib = t; }
            Places.Leg a = chain.get(ia).leg, b = chain.get(ib).leg;
            a.end = b.end;
            a.dist += b.dist;
            if (a.steps >= 0 && b.steps >= 0) a.steps += b.steps;
            a.parts.addAll(b.parts);
            for (int k = ib; k > ia; k--) chain.remove(k);
            merged++;
        }
        return merged;
    }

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