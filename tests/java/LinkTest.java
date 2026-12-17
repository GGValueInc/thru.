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
        int m2 = LegLinks.apply(c2, l2);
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

        System.out.println(fail == 0 ? "ALLE TESTS BESTANDEN" : (fail + " FEHLER"));
        if (fail != 0) System.exit(1);
    }
}
