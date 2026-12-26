package de.ggvalueinc.thru;

import android.content.Context;

import java.io.File;
import java.nio.file.Files;

/**
 * Builds the road index from the built-in package through the prepared insert, reads it
 * back and checks that ids outside [a-zA-Z0-9_-] are refused. Run from the repo root.
 */
public class TilesTest {

    private static int failed;

    private static void check(String name, boolean ok) {
        if (!ok) failed++;
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
    }

    public static void main(String[] args) throws Exception {
        Context c = new Context(Files.createTempDirectory("tiles").toFile());
        File pack = new File("android/assets/pack_vilsbiburg.json");

        int roads = Tiles.build(c, "vilsbiburg", pack);
        check("index built, roads=" + roads, roads > 0);
        check("index is ready", Tiles.ready(c, "vilsbiburg"));
        String got = Tiles.roads(c, "vilsbiburg", 48.40, 12.30, 48.50, 12.40, 100000);
        check("roads read back, chars=" + got.length(), got.length() > 2);

        String[] bad = {null, "", "a b", "a'b", "a\"b", "../x", "x<script>", "a;b"};
        for (String id : bad) {
            check("refused: " + id, !PackIds.valid(id) && !Tiles.ready(c, id)
                    && Tiles.build(c, id, pack) == -1
                    && Tiles.roads(c, id, 48.40, 12.30, 48.50, 12.40, 10).equals("[]"));
        }
        check("normal ids pass", PackIds.valid("vilsbiburg") && PackIds.valid("de-by_01"));

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
