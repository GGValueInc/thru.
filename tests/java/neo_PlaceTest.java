package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * The stops of one railway station are one place, and the ride tells the kind of transport.
 * Made-up stops, then the real list around Munich main station. Run from the repository root.
 */
public class neo_PlaceTest {
    static final double M = 1 / 111195.0;
    static final long NOON = 1_798_628_400_000L;      // 30 December 2026, 12:00 in Berlin
    static int failed = 0;

    static void check(String name, boolean ok, Object got) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name + (ok ? "" : "  got " + got));
        if (!ok) failed++;
    }

    static String feed(String id, String lines) {
        StringBuilder sb = new StringBuilder("S\t" + id + "\t" + id + "\tCC0\thttps://example.org/\t2026\tEurope/Berlin\n");
        for (String l : lines.split(" ")) { String[] f = l.split(":"); sb.append("L\t" + f[0] + "\t" + f[1] + "\t" + f[0].toUpperCase() + "\tffffff\n"); }
        return sb.toString();
    }

    static String stop(String id, String name, String lines, double north) {
        return "H\t" + id + "\t" + name + "\t" + lines + "\t" + (48 + north * M) + "\t11\n";
    }

    static Stations read(String... lists) throws Exception {
        Stations st = new Stations();
        for (String l : lists) st.read(new ByteArrayInputStream(l.getBytes("UTF-8")));
        return st;
    }

    /** Name of the place a stop called {@code name} gets, {@code gap} metres from a railway station. */
    static String placeOf(String station, String name, double gap) throws Exception {
        Stations st = read(feed("rail", "re1:2") + stop("1", station, "re1", 0), feed("local", "b1:3") + stop("2", name, "b1", gap));
        for (Stations.Hit h : st.near(48 + gap * M, 11, 5).values()) if (h.station.id.equals("2")) return h.place.name;
        return null;
    }

    static List<Seg.P> ride(double latA, double lonA, double latB, double lonB, int seconds) {
        List<Seg.P> out = new ArrayList<>();
        double len = Seg.dist(latA, lonA, latB, lonB);
        for (int s = 0; s <= 1200 + seconds; s += 10) {
            boolean moving = s > 600 && s < 600 + seconds;
            double q = Math.max(0, Math.min(1, (s - 600) / (double) seconds));
            Seg.P p = new Seg.P();
            p.ts = NOON + s * 1000L; p.acc = 8;
            p.lat = latA + q * (latB - latA); p.lon = lonA + q * (lonB - lonA);
            p.spd = moving ? len / seconds : 0; p.mot = moving ? 0.3 : 0.02;
            out.add(p);
        }
        return out;
    }

    static Seg.S transit(List<Seg.P> pts, Stations st) {
        for (Seg.S s : Seg.build(pts, st)) if (Seg.TRANSIT.equals(s.mode)) return s;
        return null;
    }

    static String line(Seg.S s) { return s == null ? null : s.line; }

    public static void main(String[] args) throws Exception {
        String[][] same = {{"Town Hbf", "Hauptbahnhof Süd"}, {"Town Hbf", "Town, Hauptbahnhof"}, {"Town Hbf", "Hauptbahnhof (U, Tram)"},
            {"Town Hbf", "HBF Ost/Arcaden"}, {"Town", "Town Bf. Nord"}, {"Town", "Town (S) West"}, {"Town (River)", "Town, Bahnhof"},
            {"Town Hbf", "Town, Busbahnhof"}, {"Town", "Town"}};
        for (String[] c : same) check(c[1] + " belongs to " + c[0], c[0].equals(placeOf(c[0], c[1], 190)), placeOf(c[0], c[1], 190));
        String[][] other = {{"Town", "Town, Abzw. Bahnhof"}, {"Town Hbf", "Village Bahnhof"}, {"Town Hbf", "Town, Bahnhofstraße"},
            {"Town", "Town, Market"}, {"Town Hbf", "Market"}};
        for (String[] c : other) check(c[1] + " does not belong to " + c[0], c[1].equals(placeOf(c[0], c[1], 50)), placeOf(c[0], c[1], 50));
        check("210 m are too far", "Hauptbahnhof Süd".equals(placeOf("Town Hbf", "Hauptbahnhof Süd", 210)), "joined");
        Stations bus = read(feed("local", "b1:3 b2:3") + stop("1", "Market", "b1", 0) + stop("2", "Market", "b2", 50));
        check("stops without a train stay apart", bus.near(48, 11, 5).values().iterator().next().place.stations.size() == 1, "joined");
        Stations chain = read(feed("rail", "re1:2") + stop("1", "Town Hbf", "re1", 0), feed("local", "b1:3")
                + stop("2", "Hauptbahnhof Süd", "b1", 150) + stop("3", "Hauptbahnhof Süd", "b1", 300));
        check("no chain of stops", chain.near(48 + 150 * M, 11, 5).values().iterator().next().place.stations.size() == 2, "chain");

        // A big station with everything; the ride starts at the platform of the S-Bahn.
        Stations st = read(feed("rail", "re1:2 s1:109") + stop("1", "Town Hbf", "re1", 0) + stop("2", "Hauptbahnhof (S)", "s1", 150)
                + stop("3", "City", "re1", 20000) + stop("4", "Suburb", "re1,s1", 6000),
                feed("local", "u1:1 t1:0 b1:3") + stop("1", "Hauptbahnhof Nord", "u1,t1,b1", 180) + stop("2", "Park", "u1", 1500)
                + stop("3", "Zoo", "t1", 1700) + stop("4", "Hill", "u1,t1,b1", 6000 + 100));
        double from = 48 + 150 * M;
        String got = line(transit(ride(from, 11, 48 + 20000 * M, 11, 1200), st));
        check("regional train", "Train RE1".equals(got), got);
        Seg.S back = transit(ride(48 + 20000 * M, 11, from, 11, 1200), st);
        check("and back", back != null && "Train RE1".equals(back.line) && back.to.place.name.equals("Town Hbf"), line(back));
        Stations.Hit a = st.near(from, 11, 5).values().iterator().next();
        check("no ride within one station", Stations.between(st.near(48, 11, 5), st.near(from, 11, 5), NOON, NOON) == null, a.place.name);

        // Several kinds go there: the pace leaves only those that move like that.
        Stations.Pace slow = new Stations.Pace(6000, 1500_000L, 10_000L, 14), fast = new Stations.Pace(6000, 400_000L, 10_000L, 30);
        String s = Stations.between(st.near(from, 11, 5), st.near(48 + 6100 * M, 11, 5), NOON, NOON, slow);
        check("6 km in 25 minutes: subway, tram or bus, two of them named", "Subway U1 / Tram T1".equals(s), s);
        s = Stations.between(st.near(from, 11, 5), st.near(48 + 6100 * M, 11, 5), NOON, NOON, new Stations.Pace(6000, 1800_000L, 10_000L, 14));
        check("6 km in 30 minutes: tram or bus", "Tram T1 / Bus B1".equals(s), s);
        s = Stations.between(st.near(from, 11, 5), st.near(48 + 6100 * M, 11, 5), NOON, NOON, new Stations.Pace(6000, 480_000L, 10_000L, 18));
        check("6 km in 8 minutes: too fast for a tram", "Subway U1 / Bus B1".equals(s), s);
        s = Stations.between(st.near(from, 11, 5), st.near(48 + 6000 * M, 11, 5), NOON, NOON, fast);
        check("108 km/h: S-Bahn or train", "S-Bahn S1 / Train RE1".equals(s), s);
        s = Stations.between(st.near(from, 11, 5), st.near(48 + 1500 * M, 11, 5), NOON, NOON, new Stations.Pace(1350, 60_000L, 0, 60));
        check("no kind fits: the line stays", "Subway U1".equals(s), s);
        s = Stations.between(st.near(from, 11, 5), st.near(48 + 6100 * M, 11, 5), NOON, NOON, new Stations.Pace(6000, 1800_000L, 1500_000L, 0));
        check("silence underground is not slowness", s != null && s.startsWith("Subway U1"), s);

        // Two lines at most: those that run all the time, then those with a number of their own, then by number.
        String[][] many = {{"3:ffffff 5:ffffff 7:ffffff", "Tram 3 / 5"}, {"3:000fff 5:ffffff 7:ffffff", "Tram 5 / 7"},
            {"3/5:ffffff 5:ffffff 7:ffffff", "Tram 5 / 7"}, {"3:000fff 5:000fff 7:001000", "none"}, {"3:001000 5:001000", "Tram 3 / 5"},
            {"3:001000 5:003000 7:003000", "Tram 5 / 7"}, {"3:001000 3:002000 5:003000 7:003000", "Tram 3 / 5"}};
        for (String[] c : many) {
            StringBuilder list = new StringBuilder("S\tx\tx\tCC0\thttps://example.org/\t2026\tEurope/Berlin\n"), ids = new StringBuilder();
            for (String l : c[0].split(" ")) {
                String[] f = l.split(":");
                String id = "l" + ids.length();
                list.append("L\t" + id + "\t0\t" + f[0] + "\t" + f[1] + "\n");
                ids.append(ids.length() == 0 ? "" : ",").append(id);
            }
            Stations t = read(list + stop("1", "A", ids.toString(), 0) + stop("2", "B", ids.toString(), 3000));
            s = Stations.between(t.near(48, 11, 5), t.near(48 + 3000 * M, 11, 5), NOON + 50 * 60_000L, NOON + 62 * 60_000L);
            boolean none = c[1].equals("none");         // 12:50 to 13:02: only line 7 runs at all
            check("two of " + c[0], (none ? "Tram 7" : c[1]).equals(s), s);
        }

        // Indoors the fix is worse: 120 m at a railway station, 60 m at any other stop.
        Stations far = read(feed("rail", "re1:2") + stop("1", "Town", "re1", 0) + stop("2", "City", "re1", 9000),
                feed("local", "b1:3") + stop("1", "Market", "b1", 20000) + stop("2", "Hill", "b1", 25000));
        Object[][] ends = {{-119, 9119, 600, "Train RE1"}, {-121, 9000, 600, null}, {0, 9121, 600, null}, {20000 - 59, 25059, 600, "Bus B1"}, {20000 - 61, 25000, 600, null}};
        for (Object[] e : ends) {
            Seg.S t = transit(ride(48 + (Integer) e[0] * M, 11, 48 + (Integer) e[1] * M, 11, (Integer) e[2]), far);
            check("from " + e[0] + " to " + e[1] + " m", e[3] == null ? t == null : e[3].equals(line(t)), line(t));
            if (t != null) check("and less sure", t.conf >= 0.5 && t.conf < 0.7, t.conf);
        }

        // The closer bus stop on the square does not hide the station.
        Stations square = read(feed("local", "u1:1 b1:3") + stop("1", "Town Hbf", "u1", 0) + stop("2", "Square", "b1", 110) + stop("3", "Park", "u1", 3000), feed("rail", "re1:2") + stop("1", "Town Hbf", "re1", 0));
        s = line(transit(ride(48 + 100 * M, 11, 48 + 3000 * M, 11, 400), square));
        check("a stop on the square", "Subway U1".equals(s), s);

        // The real list. The two halls, the subway and the tram stops of Munich main station.
        Stations real = new Stations();
        for (String id : new String[]{"franken", "oberbayern", "oberpfalz"}) real.read(new ByteArrayInputStream(Files.readAllBytes(Paths.get("packs/" + id + ".stations.txt"))));
        double[][] at = {{48.13982, 11.55791}, {48.13977, 11.56095}, {48.13924, 11.55956}};
        for (double[] p : at) for (Stations.Hit h : real.near(p[0], p[1], 60).values()) check("Munich main station is one place", h.place.name.equals("München Hbf") && h.place.stations.size() == 6, h.place.name + " " + h.place.stations.size());
        Object[][] rides = {{47.85002, 12.11920, 2400, "Train"}, {49.44472, 11.08268, 6300, "Train"}, {49.01154, 12.09631, 5400, "Train"}};
        for (int i = 0; i < rides.length; i++) for (double[] p : at) {
            got = line(transit(ride(p[0], p[1], (Double) rides[i][0], (Double) rides[i][1], (Integer) rides[i][2]), real));
            check("regional train " + i + " from any part of it", got != null && got.startsWith("Train R") && !got.contains("Bus"), got);
        }
        // Every platform of the hall, the fixes of the wait 50 to 100 m off in any direction.
        int n0 = 0, ok = 0;
        for (double[] p : platforms("München Hbf")) for (int off = 50; off <= 100; off += 25) for (int dir = 0; dir < 360; dir += 45) for (int way = 0; way < 2; way++) {
            double la = p[0] + off * Math.sin(Math.toRadians(dir)) * M, lo = p[1] + off * Math.cos(Math.toRadians(dir)) * M / Math.cos(Math.toRadians(p[0]));
            got = line(transit(way == 0 ? ride(la, lo, 47.85002, 12.11920, 2400) : ride(47.85002, 12.11920, la, lo, 2400), real));
            n0++;
            if (got != null && got.startsWith("Train R") && got.split(" / ").length <= 2) ok++;
        }
        check("poor fixes in the hall", n0 > 500 && ok == n0, ok + " of " + n0);
        String[][] named = {{"Theresienwiese", "Subway U4 / U5"}, {"Hopfenstraße", "Tram 16 / 17"}};
        for (String[] n : named) for (double[] p : at) {
            double[] q = find(n[0]);
            double d = Seg.dist(p[0], p[1], q[0], q[1]);
            got = line(transit(ride(p[0], p[1], q[0], q[1], Math.max(30, (int) (d / 60) * 10)), real));
            check(n[0] + " from any part of it", n[1].equals(got), got + " " + (int) d + " m");
        }
        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }

    static List<double[]> platforms(String name) throws Exception {
        List<double[]> out = new ArrayList<>();
        for (String l : Files.readAllLines(Paths.get("packs/oberbayern.stations.txt"))) {
            String[] f = l.split("\t");
            if (f[0].equals("H") && f[2].equals(name)) for (int i = 4; i + 1 < f.length; i += 2) out.add(new double[]{Double.parseDouble(f[i]), Double.parseDouble(f[i + 1])});
        }
        return out;
    }

    static double[] find(String name) throws Exception {
        for (String l : Files.readAllLines(Paths.get("packs/oberbayern.stations.txt"))) {
            String[] f = l.split("\t");
            if (f[0].equals("H") && f[2].equals(name)) return new double[]{Double.parseDouble(f[4]), Double.parseDouble(f[5])};
        }
        throw new IllegalStateException(name);
    }
}
