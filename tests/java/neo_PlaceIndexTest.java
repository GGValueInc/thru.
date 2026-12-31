package de.ggvalueinc.thru;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The place names of a large package: read from the file, found by the index. */
public class neo_PlaceIndexTest {
    static int failed = 0;

    static void check(String name, boolean ok, Object got) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name + (ok ? "" : "  got " + got));
        if (!ok) failed++;
    }

    static void write(File f, String s) throws Exception { Files.write(f.toPath(), s.getBytes("UTF-8")); }

    static List<String> names(File f) throws Exception {
        List<String> out = new ArrayList<>();
        PlaceIndex.read(f, p -> out.add(p.name));
        return out;
    }

    static int within(List<Places.Place> all, double lat, double lon, double m) {
        int n = 0;
        for (Places.Place p : all) if (Seg.dist(lat, lon, p.lat, p.lon) <= m) n++;
        return n;
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("places").toFile();
        File pack = new File(dir, "a.json"), index = new File(dir, "a.places");

        write(pack, "{\"id\":\"a\", \"roads\":[[1,[[1,2],[3,4]]]], \"places\" : [ [48.1, 11.2,\"cafe\",\"Inn \\\"Zur Au\\\" [1], K\\u00f6nig\"],\n"
                + "[-0.005,-0.005,\"museum\",\"Caf\u00e9 \\ud83d\\ude00\"]], \"x\":1}");
        check("quotes, brackets, commas, escapes", names(pack).toString().equals("[Inn \"Zur Au\" [1], K\u00f6nig, Caf\u00e9 \ud83d\ude00]"), names(pack));
        PlaceIndex.build(pack, index);
        List<Places.Place> hit = new ArrayList<>();
        PlaceIndex.open(index, pack).near(-0.005, -0.005, 40, hit);
        check("south and west of zero", hit.size() == 1 && "museum".equals(hit.get(0).kind), hit.size());
        write(pack, "{\"roads\":[]}");
        check("package without places", names(pack).isEmpty() && PlaceIndex.build(pack, index) == 0
                && PlaceIndex.open(index, pack) != null, names(pack));

        StringBuilder sb = new StringBuilder("{\"places\":[");
        Random r = new Random(3);
        for (int i = 0; i < 20000; i++) {
            sb.append(i == 0 ? "" : ",").append("[").append(49 + r.nextDouble() * 0.2).append(",")
                    .append(11 + r.nextDouble() * 0.2).append(",\"shop\",\"P").append(i).append("\"]");
        }
        write(pack, sb.append("]}").toString());
        check("index of the old version refused", PlaceIndex.open(index, pack) == null, "opened");
        check("all in the index", PlaceIndex.build(pack, index) == 20000, "fewer");
        List<Places.Place> all = new ArrayList<>();
        PlaceIndex.read(pack, all::add);
        PlaceIndex at = PlaceIndex.open(index, pack);
        int wrong = 0, found = 0, most = 0;
        for (int i = 0; i < 2000; i++) {
            double lat = 48.99 + r.nextDouble() * 0.22, lon = 10.99 + r.nextDouble() * 0.22;
            for (double m : new double[]{40, 300}) {
                List<Places.Place> near = new ArrayList<>();
                at.near(lat, lon, m, near);
                int n = within(all, lat, lon, m);
                if (n != within(near, lat, lon, m)) wrong++;
                found += n;
                most = Math.max(most, near.size());
            }
        }
        check("same places as a search through all", wrong == 0 && found > 1000, wrong + " of " + found);
        check("reads a small part only", most < 1000, most);

        byte[] b = Files.readAllBytes(index.toPath());
        Files.write(index.toPath(), java.util.Arrays.copyOf(b, 100));
        check("cut index refused", PlaceIndex.open(index, pack) == null, "opened");
        write(pack, "{\"places\":[[48,11,\"a\",\"b\"],[48,\"x\"");
        boolean thrown = false;
        new File(dir, "b.places").delete();
        try { PlaceIndex.build(pack, new File(dir, "b.places")); } catch (java.io.IOException e) { thrown = true; }
        check("damaged package leaves no file", thrown && dir.list().length == 2, java.util.Arrays.toString(dir.list()));
        for (File f : dir.listFiles()) f.delete();
        dir.delete();
        System.exit(failed == 0 ? 0 : 1);
    }
}
