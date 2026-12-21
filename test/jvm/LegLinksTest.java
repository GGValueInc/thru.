import de.ggvalueinc.thru.LegLinks;
import de.ggvalueinc.thru.Places;
import de.ggvalueinc.thru.Seg;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Regressionstest für das Verschmelzen von Hand verknüpfter Wegabschnitte.
 *
 * <p>Der Gerätefall vom 17.12.: Verknüpfungen wurden gespeichert, die Kette blieb
 * aber unverändert. Die Oberfläche vor 0.17.2 übergab den Start der angetippten
 * Teilzeile; applyLegLinks() verglich dagegen nur leg.start. Der Test prüft, dass
 * auch solche bereits gespeicherten Paare die richtigen Wege treffen.
 */
public class LegLinksTest {

    static int fails;

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "OK   " : "FAIL ") + what + "  " + detail);
        if (!ok) fails++;
    }

    static Seg.S part(long start, long end) {
        Seg.S s = new Seg.S();
        s.start = start;
        s.end = end;
        s.mode = "drive";
        return s;
    }

    static Places.Item leg(long start, long end, long... partStarts) {
        Places.Leg l = new Places.Leg();
        l.start = start;
        l.end = end;
        l.mode = "drive";
        l.dist = 1000;
        for (int i = 0; i < partStarts.length; i++) {
            long ps = partStarts[i];
            long pe = i + 1 < partStarts.length ? partStarts[i + 1] : end;
            l.parts.add(part(ps, pe));
        }
        Places.Item it = new Places.Item();
        it.stop = false;
        it.leg = l;
        return it;
    }

    static Places.Item stop(long start, long end) {
        Places.Stop st = new Places.Stop();
        st.start = start;
        st.end = end;
        st.lat = 48.45;
        st.lon = 12.35;
        Places.Item it = new Places.Item();
        it.stop = true;
        it.at = st;
        return it;
    }

    static List<Places.Item> chain(Places.Item... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    public static void main(String[] args) {
        // 1. Exakte Weganfänge, mit einem Ort dazwischen.
        List<Places.Item> c1 = chain(leg(1000, 2000, 1000), stop(2000, 2500),
                leg(3000, 4000, 3000));
        List<long[]> l1 = new ArrayList<>();
        l1.add(new long[]{1000, 3000});
        int m1 = LegLinks.apply(c1, l1);
        check("exact leg starts", m1 == 1 && c1.size() == 1
                        && c1.get(0).leg.start == 1000 && c1.get(0).leg.end == 4000
                        && c1.get(0).leg.parts.size() == 2,
                "merged=" + m1 + " size=" + c1.size() + " end=" + c1.get(0).leg.end);

        // 2. Alte Oberfläche: Start der angetippten Teilzeile statt Weganfang.
        List<Places.Item> c2 = chain(leg(1000, 5000, 1000, 4000), stop(5000, 5500),
                leg(6000, 9000, 6500));
        List<long[]> l2 = new ArrayList<>();
        l2.add(new long[]{4000, 6500});
        int m2 = LegLinks.apply(c2, l2);
        check("legacy part starts", m2 == 1 && c2.size() == 1
                        && c2.get(0).leg.start == 1000 && c2.get(0).leg.end == 9000
                        && c2.get(0).leg.parts.size() == 3,
                "merged=" + m2 + " size=" + c2.size() + " end=" + c2.get(0).leg.end);

        // 3. Die beiden Zeiten aus dem Protokoll vom 17.12.2026, zweite ist ein
        //    Teilabschnittsstart (07:35:42), nicht der Weganfang.
        List<Places.Item> c3 = chain(
                leg(1797491730000L, 1797492600000L, 1797491730000L, 1797492500000L),
                stop(1797492600000L, 1797492700000L),
                leg(1797492800000L, 1797493144000L, 1797492942000L));
        List<long[]> l3 = new ArrayList<>();
        l3.add(new long[]{1797491730000L, 1797492942000L});
        int m3 = LegLinks.apply(c3, l3);
        check("reported timestamps", m3 == 1 && c3.size() == 1
                        && c3.get(0).leg.end == 1797493144000L,
                "merged=" + m3 + " size=" + c3.size());

        // 4. Reihenfolge im gespeicherten Paar darf keine Rolle spielen.
        List<Places.Item> c4 = chain(leg(1000, 2000, 1000), stop(2000, 2500),
                leg(3000, 4000, 3000));
        List<long[]> l4 = new ArrayList<>();
        l4.add(new long[]{3000, 1000});
        int m4 = LegLinks.apply(c4, l4);
        check("reversed pair", m4 == 1 && c4.size() == 1,
                "merged=" + m4 + " size=" + c4.size());

        // 5. Zwei Teilzeilen desselben Wegs: nichts zu verschmelzen, kein Schaden.
        List<Places.Item> c5 = chain(leg(1000, 5000, 1000, 4000), stop(5000, 5500),
                leg(6000, 9000, 6500));
        List<long[]> l5 = new ArrayList<>();
        l5.add(new long[]{1000, 4000});
        int m5 = LegLinks.apply(c5, l5);
        check("same leg ignored", m5 == 0 && c5.size() == 3,
                "merged=" + m5 + " size=" + c5.size());

        // 6. Unbekannte Altzeiten bleiben folgenlos statt einen fremden Weg zu fressen.
        List<Places.Item> c6 = chain(leg(1000, 2000, 1000), stop(2000, 2500),
                leg(3000, 4000, 3000));
        List<long[]> l6 = new ArrayList<>();
        l6.add(new long[]{111111, 222222});
        int m6 = LegLinks.apply(c6, l6);
        check("unknown pair untouched", m6 == 0 && c6.size() == 3,
                "merged=" + m6 + " size=" + c6.size());

        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILURES");
        if (fails != 0) System.exit(1);
    }
}