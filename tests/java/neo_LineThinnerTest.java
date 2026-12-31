package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Fewer points for the map, the same shape. */
public class neo_LineThinnerTest {
    static final double M = 111195;
    static int failed = 0;

    static void check(String name, boolean ok, Object got) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name + (ok ? "" : "  got " + got));
        if (!ok) failed++;
    }

    static void add(List<Seg.P> l, double north, double east) {
        Seg.P p = new Seg.P();
        p.ts = l.size() * 5000L;
        p.lat = 49 + north / M;
        p.lon = 11 + east / (M * Math.cos(Math.toRadians(49)));
        l.add(p);
    }

    /** The largest distance of a left out point from the edge that replaces it. */
    static double off(List<Seg.P> l, int[] keep) {
        double most = 0;
        for (int k = 1; k < keep.length; k++)
            for (int i = keep[k - 1] + 1; i < keep[k]; i++)
                most = Math.max(most, LineThinner.offset(l.get(i), l.get(keep[k - 1]), l.get(keep[k])));
        return most;
    }

    static boolean ends(List<Seg.P> l, int[] k) { return k[0] == 0 && k[k.length - 1] == l.size() - 1; }

    public static void main(String[] args) {
        List<Seg.P> l = new ArrayList<>();
        check("no point", LineThinner.keep(l, new int[0]).length == 0, "some");
        add(l, 0, 0);
        check("one point", LineThinner.keep(l, new int[1]).length == 1, "other");
        add(l, 5, 0);
        check("two points", LineThinner.keep(l, new int[2]).length == 2, "other");

        l.clear();
        for (int i = 0; i <= 100; i++) add(l, 0, i * 9);
        for (int i = 1; i <= 100; i++) add(l, i * 9, 900);
        int[] k = LineThinner.keep(l, new int[l.size()]);
        check("a corner needs three points", k.length == 3 && k[1] == 100, k.length);
        int[] color = new int[l.size()];
        color[40] = 4;
        k = LineThinner.keep(l, color);
        check("a stretch of another color keeps both ends", k.length == 5 && k[1] == 39 && k[2] == 40, k.length);

        l.clear();
        for (int i = 0; i <= 400; i++) add(l, 0, i * 50);
        k = LineThinner.keep(l, new int[l.size()]);
        double edge = 0;
        for (int i = 1; i < k.length; i++) edge = Math.max(edge, (k[i] - k[i - 1]) * 50);
        check("20 km straight on without a long edge", edge <= 2500 && k.length < 20, edge);

        l.clear();
        for (int i = 0; i <= 100; i++) add(l, 0, i * 9);
        for (int i = 99; i >= 0; i--) add(l, 0, i * 9);
        k = LineThinner.keep(l, new int[l.size()]);
        check("there and back on the same way", k.length == 3 && k[1] == 100, k.length);

        Random r = new Random(4);
        l.clear();
        double n = 0, e = 0, dir = 0;
        for (int i = 0; i < 6000; i++) { add(l, n, e); dir += r.nextGaussian() * 0.15; n += 50 * Math.cos(dir); e += 50 * Math.sin(dir); }
        long t = System.nanoTime();
        k = LineThinner.keep(l, new int[l.size()]);
        long ms = (System.nanoTime() - t) / 1000000;
        check("long winding day stays within the largest budget", off(l, k) <= 8 && ends(l, k) && k.length < l.size() / 3,
                off(l, k) + " m, " + k.length);
        check("fast enough", ms < 1000, ms + " ms");
        List<Seg.P> part = l.subList(0, 500);
        k = LineThinner.keep(part, new int[500]);
        check("a normal day stays within the first one", off(part, k) <= 3 && ends(part, k), off(part, k));
        System.exit(failed == 0 ? 0 : 1);
    }
}
