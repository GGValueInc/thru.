package de.ggvalueinc.thru;

import android.content.Context;

import java.io.File;
import java.nio.file.Files;

/**
 * Builds the road index from a small package through the prepared insert, reads it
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
        StringBuilder text = new StringBuilder("{\"id\":\"franken\",\"roads\":[");
        for (int i = 0; i < 1000; i++) {
            double lat = 49.40 + i % 100 * 0.001, lon = 11.00 + i / 100 * 0.01;
            text.append(i == 0 ? "" : ",").append("[").append(i % 3).append(",[[").append(lat).append(',')
                    .append(lon).append("],[").append(lat + 0.0005).append(',').append(lon + 0.005).append("]]]");
        }
        File pack = File.createTempFile("pack", ".json");
        Files.write(pack.toPath(), text.append("],\"places\":[]}").toString().getBytes("UTF-8"));

        int roads = Tiles.build(c, "franken", pack);
        check("index built, roads=" + roads, roads == 1000);
        check("index is ready", Tiles.ready(c, "franken"));
        String got = Tiles.roads(c, "franken", 49.40, 11.00, 49.50, 11.10, 100000);
        check("roads read back, chars=" + got.length(), got.length() > 2);

        String[] bad = {null, "", "a b", "a'b", "a\"b", "../x", "x<script>", "a;b"};
        for (String id : bad) {
            check("refused: " + id, !PackIds.valid(id) && !Tiles.ready(c, id)
                    && Tiles.build(c, id, pack) == -1
                    && Tiles.roads(c, id, 49.40, 11.00, 49.50, 11.10, 10).equals("[]"));
        }
        check("normal ids pass", PackIds.valid("franken") && PackIds.valid("de-by_01"));

        // Two packages with the same roads, and one with only the edge of a tile.
        File edge = File.createTempFile("edge", ".json");
        Files.write(edge.toPath(), "{\"id\":\"edge\",\"roads\":[[0,[[49.4001,11.0001],[49.4002,11.0002]]],[0,[[49.6001,11.0001],[49.6002,11.0002]]]],\"places\":[]}".getBytes("UTF-8"));
        Tiles.build(c, "old", pack);
        Tiles.build(c, "edge", edge);
        String one = Tiles.roads(c, "franken", 49.40, 11.00, 49.50, 11.10, 5000);
        check("the same roads in two packages are drawn once", one.length() > 1000
                && one.equals(Tiles.roads(c, java.util.Arrays.asList("franken", "old"), 49.40, 11.00, 49.50, 11.10, 5000, null)));
        java.util.Set<String> covered = new java.util.HashSet<>();
        String both = Tiles.roads(c, java.util.Arrays.asList("edge", "franken"), 49.40, 11.00, 49.61, 11.10, 5000, covered);
        check("a package with only the edge of a tile does not hide the other", !both.contains("49.4001") && both.contains("49.6001")
                && both.length() > one.length());
        check("covered tiles are named", covered.contains(Tiles.tileOf(49.6001, 11.0001)) && covered.contains(Tiles.tileOf(49.41, 11.01)));

        // The database of the stub is in memory; sweep looks for the file first.
        File db = c.getDatabasePath("roads.db");
        db.getParentFile().mkdirs();
        db.createNewFile();
        Tiles.sweep(c, () -> { throw new java.io.IOException("folder not readable"); });
        check("nothing removed when the packages cannot be read", Tiles.ready(c, "old"));
        Tiles.sweep(c, () -> java.util.Arrays.asList("franken", "edge"));
        check("roads of a removed package are gone", !Tiles.ready(c, "old") && Tiles.stats(c, "old").startsWith("rows=0")
                && Tiles.roads(c, "old", 49.40, 11.00, 49.50, 11.10, 10).equals("[]"));
        check("the others stay", one.equals(Tiles.roads(c, "franken", 49.40, 11.00, 49.50, 11.10, 5000)) && Tiles.ready(c, "edge"));

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
