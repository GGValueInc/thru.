import de.ggvalueinc.thru.OwnPlaces;

import java.util.ArrayList;
import java.util.List;

/** Which places are listed in Settings and which only name a stay. */
public class PlacesSourceTest {

    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    static class Mem implements OwnPlaces.Store {
        final List<OwnPlaces.Entry> favs = new ArrayList<>();
        final List<OwnPlaces.Entry> old = new ArrayList<>();
        final List<OwnPlaces.Entry> taken = new ArrayList<>();
        long next = 1;

        void add(String name, double lat, int radius, String source) {
            favs.add(new OwnPlaces.Entry(next++, name, lat, 12.3, radius, source));
        }
        void old(String name, double lat) {
            old.add(new OwnPlaces.Entry(0, name, lat, 12.3, 0, null));
        }
        public List<OwnPlaces.Entry> entries() { return new ArrayList<>(favs); }
        public void insert(String n, double lat, double lon, int r) { add(n, lat, r, OwnPlaces.AUTO); }
        public void rename(long id, String n) {
            favs.replaceAll(e -> e.id != id ? e
                    : new OwnPlaces.Entry(id, n, e.lat, e.lon, e.radius, e.source));
        }
        public void setSource(long id, String s) {
            favs.replaceAll(e -> e.id != id ? e
                    : new OwnPlaces.Entry(id, e.name, e.lat, e.lon, e.radius, s));
        }
        public List<OwnPlaces.Entry> legacy() { return new ArrayList<>(old); }
        public List<OwnPlaces.Entry> pendingLegacy() {
            List<OwnPlaces.Entry> out = new ArrayList<>(old);
            out.removeAll(taken);
            return out;
        }
        public void markLegacy(OwnPlaces.Entry row) { taken.add(row); }

        String name(double lat) { return OwnPlaces.nameAt(favs, old, lat, 12.3); }
        int listed() { return OwnPlaces.listed(favs).size(); }
    }

    public static void main(String[] args) {
        Mem m = new Mem();
        m.add("Work", 48.6, 120, OwnPlaces.MANUAL);
        check("form entry is listed and names the stay", m.listed() == 1 && m.name(48.6).equals("Work"));

        OwnPlaces.name(m, 48.7, 12.3, "Oma");
        check("pencil name is not listed but shows", m.listed() == 1 && m.name(48.7).equals("Oma"));
        check("unnamed spot has no name", m.name(48.8).isEmpty());

        OwnPlaces.name(m, 48.6, 12.3, "Office");
        check("pencil on a form entry keeps it listed", m.listed() == 1
                && OwnPlaces.listed(m.favs).get(0).name.equals("Office"));

        m = new Mem();
        m.add("Auto", 48.6, 80, OwnPlaces.AUTO);
        m.add("Mine", 48.6002, 120, OwnPlaces.MANUAL);
        check("manual wins over a nearer auto entry", m.name(48.6).equals("Mine"));
        m.favs.removeIf(e -> e.id == 2);
        check("deleting the manual entry leaves the auto one", m.name(48.6).equals("Auto"));

        m = new Mem();
        m.old("Bakery", 48.6);
        OwnPlaces.migrate(m);
        check("takeover is auto and not listed", m.favs.size() == 1 && m.listed() == 0
                && m.favs.get(0).source.equals(OwnPlaces.AUTO) && m.name(48.6).equals("Bakery"));

        m.favs.clear();
        OwnPlaces.migrate(m);
        check("old table still names a spot without entry",
                m.favs.isEmpty() && m.name(48.6).equals("Bakery"));
        check("old table does not reach beyond 80 m", m.name(48.601).isEmpty());
        OwnPlaces.name(m, 48.6, 12.3, "");
        check("cleared old name stays cleared, unlisted", m.name(48.6).isEmpty() && m.listed() == 0);
        OwnPlaces.name(m, 48.9, 12.3, "");
        check("clearing an unknown spot creates nothing", m.favs.size() == 1);

        m = new Mem();
        m.add("Taken over", 48.6, 80, null);
        m.add("Typed", 48.7, 120, null);
        m.add("Typed wide", 48.8, 200, null);
        OwnPlaces.classify(m);
        check("old rows: radius 80 is auto, other radii manual", m.listed() == 2
                && m.favs.get(0).source.equals(OwnPlaces.AUTO));
        m.add("Form 80", 48.9, 80, OwnPlaces.MANUAL);
        OwnPlaces.classify(m);
        check("classifying again changes nothing", m.listed() == 3);

        System.out.println(failed == 0 ? "all passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
