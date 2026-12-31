package de.ggvalueinc.thru;

import java.util.Arrays;
import java.util.HashSet;

/** Packages are deleted by this list, so a doubtful catalog must give none. */
public class neo_CatalogTest {
    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        check("all ids", new HashSet<>(Arrays.asList("north", "south"))
                .equals(Catalog.ids("{\"packages\":[{\"id\":\"north\"},{\"id\":\"south\"}]}")));
        String[] bad = {null, "", "<html>login</html>", "{}", "{\"packages\":[]}", "{\"packages\":{}}",
                "{\"packages\":[{\"id\":\"north\"}", "{\"packages\":[{\"id\":\"north\"},{\"name\":\"South\"}]}",
                "{\"packages\":[{\"id\":\"north\"},{\"id\":\"../south\"}]}", "{\"packages\":[{\"id\":\"north\"},7]}"};
        for (String b : bad) check("no list from " + b, Catalog.ids(b) == null);
        System.exit(failed == 0 ? 0 : 1);
    }
}
