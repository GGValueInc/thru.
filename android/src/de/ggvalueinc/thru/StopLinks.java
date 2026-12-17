package de.ggvalueinc.thru;

import java.util.List;

/**
 * Verbindet manuell verknüpfte Aufenthalte in der Tageskette.
 *
 * <p>Zwei Aufenthalte, zwischen denen keine Strecke liegt, sind praktisch ein Ort: die
 * Ortung hat kurz ausgesetzt, oder ein Fix daneben wurde als eigener Aufenthalt gezählt.
 * In der Tagesliste stehen sie dann als zwei Einträge hintereinander, obwohl sie
 * zusammen einen Besuch ergeben. Hier werden sie zu einem Eintrag verschmolzen: der
 * Zeitraum reicht vom ersten bis zum letzten Fix, die Zahl der Besuche summiert sich.
 *
 * <p>Reine Rechnung ohne Android-Abhängigkeit, damit der Fall am Rechner prüfbar ist —
 * wie bei {@link LegLinks}.
 */
public final class StopLinks {

    private StopLinks() { }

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
            int ia = findStop(chain, pair[0]);
            int ib = findStop(chain, pair[1]);
            if (ia < 0 || ib < 0 || ia == ib) continue;
            if (ia > ib) { int t = ia; ia = ib; ib = t; }
            Places.Stop a = chain.get(ia).at, b = chain.get(ib).at;
            if (a == null || b == null) continue;
            a.end = Math.max(a.end, b.end);
            a.start = Math.min(a.start, b.start);
            a.visits = a.visits + b.visits;
            // Der benannte Ort gewinnt: hat nur einer einen Namen, gilt er für den
            // zusammengefassten Besuch. Sonst stünde am Ende "Unknown place" da, obwohl
            // einer der beiden benannt war.
            if ((a.name == null || a.name.isEmpty()) && b.name != null && !b.name.isEmpty()) {
                a.name = b.name;
                a.kind = b.kind;
            }
            if (a.steps < 0) a.steps = b.steps;
            for (int k = ib; k > ia; k--) chain.remove(k);
            merged++;
        }
        return merged;
    }

    /**
     * Sucht den Aufenthalt, zu dem eine gespeicherte Zeit gehört.
     *
     * <p>Zuerst der exakte Anfang, dann irgendein Zeitpunkt innerhalb des Aufenthalts —
     * der Anfang verschiebt sich, wenn die Ortung später anders zusammengefasst wird.
     */
    static int findStop(List<Places.Item> chain, long t) {
        int containing = -1;
        for (int i = 0; i < chain.size(); i++) {
            Places.Item it = chain.get(i);
            if (!it.stop || it.at == null) continue;
            if (it.at.start == t) return i;
            if (containing < 0 && it.at.start < t && t < it.at.end) containing = i;
        }
        return containing;
    }
}
