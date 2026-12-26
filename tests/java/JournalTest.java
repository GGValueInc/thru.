package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Folders, file names and the matching of journal media to day rows. */
public class JournalTest {

    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    static JournalPaths.Row row(String type, long start, long end, double lat, double lon) {
        JournalPaths.Row r = new JournalPaths.Row();
        r.type = type; r.start = start; r.end = end; r.lat = lat; r.lon = lon;
        return r;
    }

    static JournalPaths.Media add(List<JournalPaths.Media> all, JournalPaths.Row r) {
        JournalPaths.Media m = JournalPaths.owner(all, r);
        m.id = all.size() + 1;
        all.add(m);
        return m;
    }

    public static void main(String[] args) {
        long t = 1798200000000L;
        String name = JournalPaths.fileName(JournalPaths.IMAGE, t, 1);
        check("photo name is a timestamp", name.matches("\\d{8}-\\d{6}\\.jpg"));
        check("second file of the same second",
                JournalPaths.fileName(JournalPaths.AUDIO, t, 2).matches("\\d{8}-\\d{6}-2\\.m4a"));
        check("place folder", JournalPaths.dir("place", "p12", "image").equals("journal/places/p12/images"));
        check("movement folder", JournalPaths.dir("movement", "m7", "audio").equals("journal/movements/m7/audio"));
        boolean refused = false;
        try { JournalPaths.dir("place", "../x", "image"); } catch (IllegalArgumentException e) { refused = true; }
        check("path in owner id is refused", refused);

        List<JournalPaths.Media> all = new ArrayList<>();
        // 0.0001 degrees of latitude are about 11 m.
        JournalPaths.Media home = add(all, row("place", t, t + 600000, 48.4500, 12.3500));
        JournalPaths.Media again = add(all, row("place", t + 9000000, t + 9600000, 48.4503, 12.3500));
        check("revisit 33 m off is the same place", again.ownerId.equals(home.ownerId));
        check("anchor does not creep", again.lat == home.lat);
        check("row 44 m off, same day, shows both", JournalPaths.of(all, row("place", t + 1, t + 2, 48.4504, 12.3500)).size() == 2);
        check("row 89 m off shows none", JournalPaths.of(all, row("place", 0, 1, 48.4508, 12.3500)).isEmpty());
        JournalPaths.Media other = add(all, row("place", t, t + 1, 48.4508, 12.3500));
        check("89 m off becomes its own place", !other.ownerId.equals(home.ownerId));
        check("nearest anchor wins", other.ownerId.equals(JournalPaths.placeAt(all, 48.4505, 12.3500)));

        all.clear();
        JournalPaths.Row leg = row("movement", t + 1000000, t + 2000000, 0, 0);
        JournalPaths.Media a = add(all, leg);
        check("start shifts, leg still shows it",
                JournalPaths.of(all, row("movement", t + 1100000, t + 2000000, 0, 0)).size() == 1);
        check("growing leg keeps one owner",
                add(all, row("movement", t + 1000000, t + 2400000, 0, 0)).ownerId.equals(a.ownerId));
        JournalPaths.Media b = add(all, row("movement", t + 3000000, t + 4000000, 0, 0));
        check("other leg, other owner", !b.ownerId.equals(a.ownerId));
        check("linked legs show all",
                JournalPaths.of(all, row("movement", t + 1000000, t + 4000000, 0, 0)).size() == 3);
        check("a stop row never shows movement media",
                JournalPaths.of(all, row("place", t, t + 9000000, 0, 0)).isEmpty());

        List<JournalPaths.Row> rows = new ArrayList<>();
        rows.add(leg);
        check("unmatched media of the day stay reachable",
                JournalPaths.loose(all, rows, t, t + 86400000).equals(Collections.singletonList(b)));
        check("other days stay out", JournalPaths.loose(all, rows, t + 86400000, t + 172800000).isEmpty());

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
