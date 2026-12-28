import de.ggvalueinc.thru.StayNames;

import java.util.ArrayList;
import java.util.List;

/** A name given on the day list belongs to one stay, whatever else lies at the same place. */
public class StayNamesTest {

    static int failed = 0;
    static final long MIN = 60000L;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    static class Mem implements StayNames.Store {
        final List<StayNames.Entry> rows = new ArrayList<>();   // newest first
        long next = 1;

        public List<StayNames.Entry> touching(long start, long end) {
            List<StayNames.Entry> out = new ArrayList<>(rows);
            out.removeIf(e -> e.start >= end || e.end <= start);
            return out;
        }
        public void insert(long start, long end, double lat, double lon, String name) {
            rows.add(0, new StayNames.Entry(next++, start, end, lat, lon, name));
        }
        public void delete(long id) { rows.removeIf(e -> e.id == id); }

        void name(long from, long to, String name) {
            StayNames.set(this, from * MIN, to * MIN, 48.45, 12.35, name);
        }
        /** Name of the stay, null if nothing was ever set for it. */
        String at(long from, long to) {
            StayNames.Entry e = StayNames.at(rows, from * MIN, to * MIN);
            return e == null ? null : e.name;
        }
    }

    public static void main(String[] args) {
        Mem m = new Mem();
        m.name(0, 10, "Edeka");
        m.name(12, 20, "Aldi");
        m.name(25, 30, "dm");
        check("three stays at one spot keep three names",
                "Edeka".equals(m.at(0, 10)) && "Aldi".equals(m.at(12, 20)) && "dm".equals(m.at(25, 30)));
        check("a further stay at the spot has none", m.at(40, 50) == null);

        m.name(12, 20, "Lidl");
        check("renaming changes one stay and leaves one entry each", m.rows.size() == 3
                && "Edeka".equals(m.at(0, 10)) && "Lidl".equals(m.at(12, 20)) && "dm".equals(m.at(25, 30)));

        m.name(12, 20, "");
        check("deleting one name leaves the others", "".equals(m.at(12, 20))
                && "Edeka".equals(m.at(0, 10)) && "dm".equals(m.at(25, 30)));

        m = new Mem();
        m.name(0, 5, "Home");
        check("a running stay keeps its name while it grows", "Home".equals(m.at(0, 300)));
        check("shifted edges keep the name", "Home".equals(m.at(1, 6)));
        m.name(0, 300, "Office");
        check("renaming the grown stay replaces the entry",
                m.rows.size() == 1 && "Office".equals(m.at(0, 300)));

        m = new Mem();
        m.name(0, 60, "Gym");                    // one row made of the stays 0-20 and 30-60
        check("a merged row names all stays it consists of",
                "Gym".equals(m.at(0, 20)) && "Gym".equals(m.at(30, 60)));
        m.name(30, 60, "Pool");
        check("after a split only the renamed part changes",
                "Gym".equals(m.at(0, 20)) && "Pool".equals(m.at(30, 60)));
        m.name(0, 20, "Bar");
        check("the same start does not replace the wider entry",
                "Bar".equals(m.at(0, 20)) && "Pool".equals(m.at(30, 60)));

        m = new Mem();
        m.name(10, 20, "Cafe");
        check("neighbours that only touch or barely overlap stay unnamed",
                m.at(0, 10) == null && m.at(20, 30) == null && m.at(0, 12) == null);

        System.out.println(failed == 0 ? "all passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
