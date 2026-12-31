package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Which of two station lists is the older one, whichever side it comes from. */
public class neo_ListAgeTest {
    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    static InputStream list(String period, String retrieved) {
        return new ByteArrayInputStream(("# thru stations 1 0000000000000000\nS\tsource\tname\tlicence\turl\t" + period
                + "\tEurope/Berlin" + (retrieved.isEmpty() ? "" : "\t" + retrieved) + "\n").getBytes());
    }

    /** Older one way round, not the other way. */
    static void order(String name, String[] a, String[] b) throws IOException {
        check(name, Stations.older(list(a[0], a[1]), list(b[0], b[1])) && !Stations.older(list(b[0], b[1]), list(a[0], a[1])));
    }

    public static void main(String[] args) throws IOException {
        String[] year = {"20261213-20271211", ""}, dec = {"20261226-20270125", "2026-12-31"};
        order("a list of a year without day of download", year, dec);
        order("next month", dec, new String[]{"20270125-20270224", "2027-01-24"});
        order("same period, downloaded later", dec, new String[]{"20261226-20270125", "2027-01-05"});
        order("downloaded later, period starts earlier", dec, new String[]{"20261213-20271211", "2027-01-05"});
        order("same day of download, later period", dec, new String[]{"20270101-20270131", "2026-12-31"});
        check("the same age is not older", !Stations.older(list(dec[0], dec[1]), list(dec[0], dec[1])));
        order("a list without any date", new String[]{"", ""}, dec);
        System.exit(failed == 0 ? 0 : 1);
    }
}
