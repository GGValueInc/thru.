package de.ggvalueinc.thru;
import java.util.ArrayList;
import java.util.List;

/** Prüft StopLinks.apply und LegLinks.apply am Rechner, ohne Android. */
public class LinkTest {

    static Places.Item stop(long start, long end, String name) {
        Places.Item it = new Places.Item();
        it.stop = true;
        it.at = new Places.Stop();
        it.at.start = start;
        it.at.end = end;
        it.at.lat = 48.14;
        it.at.lon = 11.58;
        it.at.name = name;
        return it;
    }

    static Places.Item leg(long start, long end, double dist) {
        Places.Item it = new Places.Item();
        it.stop = false;
        it.leg = new Places.Leg();
        it.leg.start = start;
        it.leg.end = end;
        it.leg.dist = dist;
        it.leg.parts = new ArrayList<>();
        return it;
    }

    static Places.Item withPart(Places.Item it, String mode) {
        Seg.S s = new Seg.S();
        s.start = it.leg.start;
        s.end = it.leg.end;
        s.mode = mode;
        it.leg.mode = mode;
        it.leg.parts.add(s);
        return it;
    }

    static List<long[]> pair(long a, long b) {
        List<long[]> l = new ArrayList<>();
        l.add(new long[]{a, b});
        return l;
    }

    static int check(String name, boolean ok) {
        System.out.println((ok ? "PASS" : "FAIL") + "  " + name);
        return ok ? 0 : 1;
    }

    public static void main(String[] args) {
        int fail = 0;

        // Fall 1: zwei Aufenthalte direkt hintereinander, ohne Weg dazwischen
        List<Places.Item> chain = new ArrayList<>();
        chain.add(stop(1000, 2000, ""));
        chain.add(stop(3000, 4000, "Penny"));
        List<long[]> links = new ArrayList<>();
        links.add(new long[]{1000, 3000});
        int merged = StopLinks.apply(chain, links);
        boolean ok1 = merged == 1 && chain.size() == 1
                && chain.get(0).at.start == 1000 && chain.get(0).at.end == 4000
                && "Penny".equals(chain.get(0).at.name);
        System.out.println((ok1 ? "PASS" : "FAIL") + "  Aufenthalte verschmolzen: merged=" + merged
                + " size=" + chain.size()
                + (chain.size() == 1 ? (" start=" + chain.get(0).at.start + " end=" + chain.get(0).at.end) : ""));
        if (!ok1) fail++;

        // Fall 2: zwei Wege mit Ort dazwischen werden zu einem Weg
        List<Places.Item> c2 = new ArrayList<>();
        c2.add(leg(1000, 2000, 800));
        c2.add(stop(2500, 3000, "Penny"));
        c2.add(leg(3500, 4000, 700));
        List<long[]> l2 = new ArrayList<>();
        l2.add(new long[]{1000, 3500});
        int m2 = LegLinks.apply(c2, l2, 10000);
        boolean ok2 = m2 == 1 && c2.size() == 1 && c2.get(0).leg.dist == 1500
                && c2.get(0).leg.end == 4000;
        System.out.println((ok2 ? "PASS" : "FAIL") + "  Wege verschmolzen: merged=" + m2
                + " size=" + c2.size()
                + (c2.size() == 1 ? (" dist=" + c2.get(0).leg.dist) : ""));
        if (!ok2) fail++;

        // Fall 3: Verknüpfung, deren Zeit nicht mehr existiert, darf nichts kaputt machen
        List<Places.Item> c3 = new ArrayList<>();
        c3.add(stop(1000, 2000, ""));
        List<long[]> l3 = new ArrayList<>();
        l3.add(new long[]{1000, 9999});
        int m3 = StopLinks.apply(c3, l3);
        boolean ok3 = m3 == 0 && c3.size() == 1;
        System.out.println((ok3 ? "PASS" : "FAIL") + "  unbekannte Zeit bleibt folgenlos: merged=" + m3);
        if (!ok3) fail++;

        // Lücken stehen nicht in der Kette: Start = Ende des Eintrags davor.
        // Fall 4: Lücke + Lücke, der GPS-Weg dazwischen bleibt mit Strecke erhalten
        List<Places.Item> c4 = new ArrayList<>();
        c4.add(stop(1000, 2000, "A"));
        c4.add(withPart(leg(5000, 6000, 900), "drive"));
        c4.add(stop(9000, 10000, "B"));
        int m4 = LegLinks.apply(c4, pair(2000, 6000), 20000);
        fail += check("Luecke + Luecke", m4 == 1 && c4.size() == 3 && c4.get(1).leg.start == 2000
                && c4.get(1).leg.end == 9000 && c4.get(1).leg.dist == 900
                && "drive".equals(c4.get(1).leg.mode) && c4.get(1).leg.parts.size() == 1);

        // Fall 5: Lücke + Weg mit GPS
        List<Places.Item> c5 = new ArrayList<>();
        c5.add(stop(1000, 2000, "A"));
        c5.add(withPart(leg(5000, 6000, 900), "drive"));
        int m5 = LegLinks.apply(c5, pair(2000, 5000), 20000);
        fail += check("Luecke + Weg", m5 == 1 && c5.size() == 2 && c5.get(1).leg.start == 2000
                && c5.get(1).leg.end == 6000 && c5.get(1).leg.dist == 900
                && "drive".equals(c5.get(1).leg.mode));

        // Fall 6: zwei reine Lücken, die zweite nach dem letzten Eintrag
        List<Places.Item> c6 = new ArrayList<>();
        c6.add(stop(1000, 2000, "A"));
        c6.add(stop(3000, 4000, "B"));
        int m6 = LegLinks.apply(c6, pair(2000, 4000), 20000);
        fail += check("zwei reine Luecken", m6 == 1 && c6.size() == 2 && c6.get(1).leg.start == 2000
                && c6.get(1).leg.end == 20000 && c6.get(1).leg.parts.isEmpty());

        // Fall 7: nur ein Eintrag, Weg + Lücke danach
        List<Places.Item> c7 = new ArrayList<>();
        c7.add(withPart(leg(1000, 2000, 500), "walk"));
        int m7 = LegLinks.apply(c7, pair(1000, 2000), 8000);
        fail += check("Weg + Luecke danach", m7 == 1 && c7.size() == 1 && c7.get(0).leg.end == 8000);

        // Fall 8: Gegenstück fehlt, dann wird auch keine Lücke eingesetzt
        List<Places.Item> c8 = new ArrayList<>();
        c8.add(stop(1000, 2000, "A"));
        int m8 = LegLinks.apply(c8, pair(2000, 99999), 20000);
        fail += check("fehlendes Gegenstueck folgenlos", m8 == 0 && c8.size() == 1);

        // Fall 9: zwei Paare mit derselben Lücke
        List<Places.Item> c9 = new ArrayList<>();
        c9.add(stop(1000, 2000, "A"));
        c9.add(withPart(leg(5000, 6000, 900), "drive"));
        c9.add(stop(7000, 8000, "B"));
        c9.add(withPart(leg(9000, 9500, 100), "drive"));
        List<long[]> l9 = pair(2000, 5000);
        l9.add(new long[]{2000, 9000});
        int m9 = LegLinks.apply(c9, l9, 20000);
        fail += check("zwei Paare mit derselben Luecke", m9 == 2 && c9.size() == 2
                && c9.get(1).leg.end == 9500 && c9.get(1).leg.dist == 1000);

        System.out.println(fail == 0 ? "ALLE TESTS BESTANDEN" : (fail + " FEHLER"));
        if (fail != 0) System.exit(1);
    }
}
