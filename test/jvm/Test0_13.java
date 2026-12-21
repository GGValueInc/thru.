import de.ggvalueinc.thru.Seg;
import de.ggvalueinc.thru.Places;

import java.util.ArrayList;
import java.util.List;

/** Prüft die zwei neuen Regeln ohne Telefon: Fahrzeug pro Weg, Orte zusammenfassen. */
public class Test0_13 {

    static int fails = 0;

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "OK   " : "FAIL ") + what + "  " + detail);
        if (!ok) fails++;
    }

    // Punkte entlang einer Geraden, mit vorgegebenen Geschwindigkeiten (m/s) im Abstand von 15 s
    static List<Seg.P> line(long t0, double lat0, double lon0, double[] speeds) {
        List<Seg.P> out = new ArrayList<Seg.P>();
        double lat = lat0, lon = lon0;
        for (int i = 0; i < speeds.length; i++) {
            Seg.P p = new Seg.P();
            p.ts = t0 + i * 15000L;
            p.lat = lat; p.lon = lon;
            p.acc = 10; p.spd = speeds[i]; p.cad = 0; p.mot = 0.2;
            out.add(p);
            lat += (speeds[i] * 15.0) / 111320.0;
        }
        return out;
    }

    public static void main(String[] a) {
        // 1) Flos Fahrt 08:06–08:13: Pendeln zwischen 5 und 12,7 m/s.
        double[] drive = {3.1, 4.9, 8.3, 7.1, 7.6, 8.4, 9.4, 12.7, 5.8, 5.3, 1.0, 7.8, 9.1, 8.0};
        List<Seg.S> segs = Seg.build(line(1796972775000L, 48.4489, 12.3634, drive));
        String mode = segs.isEmpty() ? "-" : segs.get(0).mode;
        check("Fahrt 5-12,7 m/s wird Fahrzeug", "drive".equals(mode), "mode=" + mode);

        // 2) Echtes Rad: 4 bis 7 m/s, nie über 8
        double[] bike = {4.0, 5.2, 6.1, 4.8, 6.9, 5.5, 6.2, 4.4, 5.9, 6.6, 5.1, 4.9};
        List<Seg.S> segs2 = Seg.build(line(1796972775000L, 48.4489, 12.3634, bike));
        String mode2 = segs2.isEmpty() ? "-" : segs2.get(0).mode;
        check("Rad 4-7 m/s bleibt Rad", "cycle".equals(mode2), "mode=" + mode2);

        // 3) Zwei Besuche zu Hause, dazwischen 60 Meter Zucken -> ein Aufenthalt
        List<Places.Item> chain = new ArrayList<Places.Item>();
        chain.add(stop(0L, 3600000L, 48.4489, 12.3634, "Home"));
        chain.add(leg(3600000L, 3900000L, 60, "walk"));
        chain.add(stop(3900000L, 7200000L, 48.4489, 12.3634, "Home"));
        Places.mergeSamePlace(chain);
        check("Zwei Besuche zu Hause werden einer", chain.size() == 1, "items=" + chain.size());
        check("Besuche werden gezählt", chain.size() == 1 && chain.get(0).at.visits == 2,
                "visits=" + (chain.size() == 1 ? chain.get(0).at.visits : -1));

        // 4) Echter Spaziergang von 1,2 km trennt weiterhin
        List<Places.Item> chain2 = new ArrayList<Places.Item>();
        chain2.add(stop(0L, 3600000L, 48.4489, 12.3634, "Home"));
        chain2.add(leg(3600000L, 4500000L, 1200, "walk"));
        chain2.add(stop(4500000L, 7200000L, 48.4489, 12.3634, "Home"));
        Places.mergeSamePlace(chain2);
        check("Echter Weg trennt die Besuche", chain2.size() == 3, "items=" + chain2.size());

        // 5) Verschiedene Orte bleiben getrennt
        List<Places.Item> chain3 = new ArrayList<Places.Item>();
        chain3.add(stop(0L, 3600000L, 48.4489, 12.3634, "Home"));
        chain3.add(leg(3600000L, 3900000L, 60, "walk"));
        chain3.add(stop(3900000L, 7200000L, 48.4600, 12.3550, "Kindergarten St. Martin"));
        Places.mergeSamePlace(chain3);
        check("Andere Orte bleiben getrennt", chain3.size() == 3, "items=" + chain3.size());

        System.out.println(fails == 0 ? "ALLE PRUEFUNGEN BESTANDEN" : fails + " FEHLER");
        if (fails > 0) System.exit(1);
    }

    static Places.Item stop(long s, long e, double lat, double lon, String name) {
        Places.Stop st = new Places.Stop();
        st.start = s; st.end = e; st.lat = lat; st.lon = lon; st.n = 10; st.name = name;
        Places.Item i = new Places.Item(); i.stop = true; i.at = st; return i;
    }

    static Places.Item leg(long s, long e, double dist, String mode) {
        Places.Leg l = new Places.Leg();
        l.start = s; l.end = e; l.dist = dist; l.mode = mode;
        Places.Item i = new Places.Item(); i.stop = false; i.leg = l; return i;
    }
}
