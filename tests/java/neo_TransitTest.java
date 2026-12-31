package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Rides, transit and its line hints on made-up days; no recorded data. */
public class neo_TransitTest {
    static final double LAT = 49.0, LON = 11.0;
    static final double M_LAT = 1 / 111195.0;
    static int failed = 0;

    static List<Seg.P> pts;
    static long now;
    static double north;

    static void start() { pts = new ArrayList<>(); now = 1_700_000_000_000L; north = 0; }

    static Seg.P add(int seconds, double metres, double spd, int cad) {
        now += seconds * 1000L;
        north += metres;
        Seg.P p = new Seg.P();
        p.ts = now; p.lat = LAT + north * M_LAT; p.lon = LON; p.acc = 8;
        p.spd = spd; p.cad = cad;
        p.mot = cad > 0 ? 1.3 : spd > 0 ? 0.35 : 0.02;
        p.afr = cad > 0 ? 2 : spd > 0 ? 7 : 0;
        p.gyr = cad > 0 ? 0.5 : spd > 0 ? 0.12 : 0.01;
        p.gfr = cad > 0 ? 2 : 0.25;
        p.gax = 0.4;
        pts.add(p);
        return p;
    }

    static void stay(int minutes) { for (int i = 0; i < minutes; i++) add(60, 0, 0, 0); }
    static void walk(int minutes) { for (int i = 0; i < minutes * 6; i++) add(10, 13, 1.3, 110); }

    /** Bus with a halt of 30 s every 250 m; the pieces between are shorter than 90 s. */
    static void bus(int metres) {
        for (int m = 0; m < metres; m += 250) {
            for (int i = 0; i < 5; i++) add(6, 50, 8.3, 0);
            for (int i = 0; i < 3; i++) add(10, 0, 0, 0);
        }
    }

    static ByteArrayInputStream text(String s) throws Exception { return new ByteArrayInputStream(s.getBytes("UTF-8")); }

    static Stations stations(double... norths) throws Exception {
        String[] all = new String[norths.length];
        java.util.Arrays.fill(all, "u3");
        return stations(all, norths);
    }

    /** The made-up days start at 23:13 Berlin time; the night bus n13 runs from 1 to 5 am. */
    static Stations stations(String[] lines, double... norths) throws Exception {
        StringBuilder sb = new StringBuilder("# source\nH\tearly\tNo feed yet\tu3\t49\t11\n"
                + "S\tT\tTest feed\tCC0\thttps://example.org/\t2026\tEurope/Berlin\n"
                + "broken line\nH\tx\ty\tu3\tno\tnumber\n"
                + "L\tu3\t1\tU3\tffffff\nL\tu2\t1\tU2\tffffff\nL\tt8\t0\t8\tffffff\n"
                + "L\tb36\t3\t36\tffffff\nL\tn13\t3\tN13\t1e\nL\ts1\t109\tS1\tffffff\nL\tr30\t2\tRB 30\tffffff\nL\tb94\t3\t94\tffffff\nL\tb9\t3\t9\tffffff\nL\todd\t99\tX\tffffff\n");
        for (int i = 0; i < norths.length; i++) {
            double n = norths[i];
            sb.append("H\ts").append((long) n).append("\tStop ").append((long) n).append('\t')
              .append(lines[i]).append('\t')
              .append(LAT + n * M_LAT).append('\t').append(LON).append('\n');
        }
        Stations st = new Stations();
        st.read(new ByteArrayInputStream(sb.toString().getBytes("UTF-8")));
        return st;
    }

    static String modes(List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder();
        for (Seg.S s : segs) {
            sb.append(sb.length() > 0 ? " " : "").append(s.mode);
            if (s.line != null) sb.append('[').append(s.line).append(']');
        }
        return sb.toString();
    }

    static void check(String name, boolean ok, Object got) {
        System.out.println((ok ? "OK    " : "FAIL  ") + name + (ok ? "" : "  -> " + got));
        if (!ok) failed++;
    }

    static void noStillDistance(String name, List<Seg.S> segs) {
        for (Seg.S s : segs) if (Seg.STILL.equals(s.mode) && s.dist != 0) {
            check(name + ": a stay covers no distance", false, s.dist);
            return;
        }
        check(name + ": a stay covers no distance", true, null);
    }

    public static void main(String[] args) throws Exception {
        // Walk to the stop, ride 2 km in pieces, walk on
        start(); stay(10); walk(5); double from = north; bus(2000); double to = north; walk(5); stay(10);
        List<Seg.S> l = Seg.build(pts, stations(from, to));
        check("bus between two stations", modes(l).equals("still walk transit[Subway U3] walk still"), modes(l));
        if (l.size() == 5) {
            Seg.S t = l.get(2);
            check("distance of the ride", Math.abs(t.dist - 2000) < 100, t.dist);
            check("confidence of the ride", t.conf > 0.8 && t.conf <= 0.9, t.conf);
        }
        noStillDistance("bus", l);

        l = Seg.build(pts, new Stations());
        check("same ride without stations", modes(l).equals("still walk drive walk still"), modes(l));
        l = Seg.build(pts, stations(from));
        check("only the start at a station", modes(l).equals("still walk drive walk still"), modes(l));
        l = Seg.build(pts, stations(from - 61, to));
        check("start 61 m away", modes(l).equals("still walk drive walk still"), modes(l));
        l = Seg.build(pts, stations(from + 1000));
        check("a station only on the way", modes(l).equals("still walk drive walk still"), modes(l));

        String[][] pairs = {
            {"b36", "b36,t8", "[Bus 36]"}, {"t8,n13", "n13,t8", "[Tram 8]"},
            {"u2,u3", "u3,u2", "[Subway U2 / U3]"}, {"b36,t8", "t8,b36", "[Tram 8 / Bus 36]"},
            {"b94,b36,b9", "b9,b36,b94", "[Bus 9 / 36]"}, {"r30", "r30", "[Train RB 30]"},
            {"b36,u3,b94", "b94,b36,u3", "[Subway U3 / Bus 36]"}, {"odd", "odd", ""},
            {"u3", "b36", ""}, {"s1", "s1", "[S-Bahn S1]"}, {"n13", "n13", ""},
            {"gone", "gone", ""}};
        for (String[] c : pairs) {
            l = Seg.build(pts, stations(new String[]{c[0], c[1]}, from, to));
            check("lines " + c[0] + " and " + c[1],
                    modes(l).equals("still walk " + (c[2].isEmpty() ? "drive" : "transit" + c[2]) + " walk still"), modes(l));
        }

        // Change of line at one station: a few steps to the next platform, or a long wait
        start(); stay(10); from = north; bus(1500); double mid = north;
        for (int i = 0; i < 4; i++) add(10, 10, 1, 110);
        bus(1500); to = north; stay(10);
        l = Seg.build(pts, stations(new String[]{"t8", "t8,b36", "b36"}, from, mid, to));
        check("change of line stays two rides",
                modes(l).equals("still transit[Tram 8] transit[Bus 36] still"), modes(l));
        start(); stay(10); from = north; bus(1500); mid = north;
        for (int i = 0; i < 9; i++) add(15, 0, 0, 0);
        bus(1500); to = north; stay(10);
        l = Seg.build(pts, stations(new String[]{"t8", "t8,b36", "b36"}, from, mid, to));
        check("change of line with a wait",
                modes(l).equals("still transit[Tram 8] still transit[Bus 36] still"), modes(l));

        // Underground: silence, then the next fix 1.2 km on
        start(); stay(10); from = north; add(180, 1200, 0, 46); to = north; walk(5); stay(10);
        l = Seg.build(pts, stations(from, to));
        check("underground jump", modes(l).equals("still transit[Subway U3] walk still"), modes(l));
        noStillDistance("underground", l);

        // Straight from the stay into the bus and into the next stay
        start(); stay(10); from = north; bus(1500); to = north; stay(10);
        l = Seg.build(pts, stations(from, to));
        check("stay, bus, stay", modes(l).equals("still transit[Subway U3] still"), modes(l));
        noStillDistance("stay, bus, stay", l);

        // On foot from station to station
        start(); stay(10); from = north; walk(10); to = north; stay(10);
        l = Seg.build(pts, stations(from, to));
        check("walking between two stations", modes(l).equals("still walk still"), modes(l));

        // Silence on foot: 300 m in four minutes with steps before and after
        start(); stay(10); walk(3); add(240, 310, 0, 105); walk(3); stay(10);
        l = Seg.build(pts, stations(0, 1000));
        check("silence during a walk", modes(l).equals("still walk still"), modes(l));

        // By bike from stop to stop
        start(); stay(10); from = north;
        for (int i = 0; i < 60; i++) {
            Seg.P p = add(10, 50, 5, 0);
            p.mot = 0.5; p.afr = 0.4; p.gyr = 0.35; p.gfr = 1.2; p.gax = 0.85;
        }
        to = north; stay(10);
        l = Seg.build(pts, stations(from, to));
        check("clear bike ride between two stations", modes(l).equals("still cycle still"), modes(l));

        // Impossible frequencies and pauses in the step rate
        start(); walk(3);
        double cad = Profiles.features(pts).cadMean;
        pts.get(4).gfr = 39500; pts.get(9).afr = 1000;
        Profiles.F f = Profiles.features(pts);
        check("impossible frequency ignored", Math.abs(f.gyrFreq - 2) < 0.01 && Math.abs(f.accFreq - 2) < 0.01, f.gyrFreq);
        check("step rate without pauses", Math.abs(cad - 110) < 0.01, cad);
        for (int i = 0; i < 9; i++) pts.get(i).cad = 0;
        check("zeros count for the step rate", Math.abs(Profiles.features(pts).cadMean - 55) < 0.01,
                Profiles.features(pts).cadMean);
        for (Seg.P p : pts) { p.gfr = 5000; p.afr = 5000; }
        f = Profiles.features(pts);
        check("no believable frequency is unknown", Double.isNaN(f.gyrFreq) && Double.isNaN(f.accFreq)
                && Profiles.rate(f).conf > 0, f.gyrFreq);

        // Two feeds at one stop: ids are only unique within a feed
        Stations two = new Stations();
        two.read(text("S\tA\tA\tCC0\thttps://a.example/\t2026\tEurope/Berlin\nL\t1\t3\t36\tffffff\n"
                + "H\t1\tHere\t1\t49\t11\nH\t2\tThere\t1\t49.1\t11\n"
                + "S\tB\tB\tODbL\thttps://b.example/\t2026\tEurope/Berlin\nL\t1\t0\t8\tffffff\n"
                + "H\t1\tHere\t1\t49.0001\t11\nH\t2\tElsewhere\t1\t50\t11\n"));
        check("both feeds listed", two.feeds().size() == 2 && two.size() == 4, two.feeds().size());
        String only = Stations.between(two.near(49, 11, 60), two.near(49.1, 11, 60), 0, 0);
        check("lines stay within their feed", "Bus 36".equals(only), only);

        Stations.Hit[] pair = Stations.pair(two.near(49, 11, 60), two.near(49.1, 11, 60), 0, 0);
        check("stations of the feed with the line", pair != null && pair[0].station.feed.source.equals("A")
                && pair[0].station.name.equals("Here") && pair[1].station.name.equals("There")
                && pair[1].lat == 49.1, "other");
        check("no line, no stations", Stations.pair(two.near(49.1, 11, 60), two.near(50, 11, 60), 0, 0) == null, "pair");
        check("timetable period: the newest feed of a list counts",
                Stations.older(text("S\tA\tA\tx\ty\t2026\tz\n"), text("S\tA\tA\tx\ty\t2025\tz\nS\tB\tB\tx\ty\t2027\tz\n"))
                && Stations.older(text("nothing"), text("S\tA\tA\tx\ty\t2026\tz\n")), "other");

        // Lists of one download belong together, of two downloads they do not: ids change
        String head = "S\tA\tA\tCC0\thttps://a.example/\t2026\tEurope/Berlin\t2026-12-31\nL\t1\t3\t36\tffffff\n";
        String north = "H\t1\tHere\t1\t49\t11\n", south = "H\t2\tThere\t1\t49.1\t11\n";
        Stations same = new Stations(), mixed = new Stations();
        same.read(text(head + north)); same.read(text(head + south));
        mixed.read(text(head + north)); mixed.read(text(head.replace("12-31", "11-30") + south));
        check("two areas of one download", same.feeds().size() == 1 && "Bus 36".equals(
                Stations.between(same.near(49, 11, 60), same.near(49.1, 11, 60), 0, 0)), same.feeds().size());
        check("two downloads stay apart", mixed.feeds().size() == 2 && mixed.size() == 2
                && Stations.between(mixed.near(49, 11, 60), mixed.near(49.1, 11, 60), 0, 0) == null, mixed.feeds().size());

        // A list is only accepted whole
        byte[] raw = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("packs/franken.stations.txt"));
        String v = Stations.version(new ByteArrayInputStream(raw));
        check("version of the list", v != null && new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("packs/catalog.json")), "UTF-8").contains(v), v);
        check("cut off list", Stations.version(new ByteArrayInputStream(raw, 0, raw.length - 1)) == null, "accepted");
        check("no list", Stations.version(text("<html>login</html>")) == null, "accepted");

        // The real list, run from the repository root
        Stations st = new Stations();
        st.read(new ByteArrayInputStream(raw));
        Map<Stations.Feed, Stations.Hit> k = st.near(49.46329, 11.07853, 60), r = st.near(49.45669, 11.08939, 60);
        check("real list", st.size() > 5000 && k.size() == 1
                && "Nürnberg Kaulbachplatz".equals(k.values().iterator().next().station.name), st.size());
        long noon = 1_798_628_400_000L;      // 30 December 2026, 12:00 in Berlin
        check("real line", "Subway U3".equals(Stations.between(k, r, noon, noon)), Stations.between(k, r, noon, noon));
        check("nothing near", st.near(52.52, 13.40, 60).isEmpty(), "hit");

        System.out.println(failed == 0 ? "ALL AS EXPECTED" : failed + " FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }
}
