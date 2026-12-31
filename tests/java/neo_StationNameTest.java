package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/** Stays without a name take the name of the closest station, all others keep theirs. */
public class neo_StationNameTest {
    static final double M = 1 / 111195.0;
    static int failed = 0;

    static Places.Item stay(String name, String kind, double north, double spread) {
        Places.Item it = new Places.Item();
        it.stop = true;
        it.at = new Places.Stop();
        it.at.name = name; it.at.kind = kind; it.at.spread = spread;
        it.at.lat = 48 + north * M; it.at.lon = 12;
        return it;
    }

    static Places.Item lasting(long ms) {
        Places.Item it = stay(Places.UNKNOWN, "", 7, 10);
        it.at.start = 1_000_000L; it.at.end = it.at.start + ms;
        return it;
    }

    static Stations stations(String... feeds) throws Exception {
        Stations st = new Stations();
        for (String f : feeds) st.read(new ByteArrayInputStream(f.getBytes("UTF-8")));
        return st;
    }

    static String feed(String id, Object... nameNorth) {
        StringBuilder sb = new StringBuilder("S\t" + id + "\t" + id + "\tCC0\thttps://example.org/\t2026\tEurope/Berlin\nL\t1\t3\t1\tffffff\n");
        for (int i = 0; i < nameNorth.length; i += 2) {
            sb.append("H\t" + i + "\t" + nameNorth[i] + "\t1\t" + (48 + ((Number) nameNorth[i + 1]).doubleValue() * M) + "\t12\n");
        }
        return sb.toString();
    }

    static void check(String what, Places.Item it, Stations st, String name, String kind) {
        List<Places.Item> chain = new ArrayList<>();
        Places.Item way = new Places.Item();
        way.leg = new Places.Leg();
        chain.add(way);
        chain.add(it);
        Places.nameAtStations(chain, st);
        boolean ok = name.equals(it.at.name) && kind.equals(it.at.kind) && chain.size() == 2;
        System.out.println((ok ? "PASS  " : "FAIL  ") + what + (ok ? "" : "  got " + it.at.name + " " + it.at.kind));
        if (!ok) failed++;
    }

    /** A stay with a name from the map package between a ride and a walk. */
    static void beside(String what, Places.Item it, Stations st, String mode, double stationNorth, boolean before, String name) {
        Seg.S s = new Seg.S();
        s.mode = mode;
        for (Stations.Hit h : st.near(48 + stationNorth * M, 12, 5).values()) { if (before) s.to = h; else s.from = h; }
        Places.Item ride = new Places.Item(), walk = new Places.Item();
        ride.leg = new Places.Leg(); ride.leg.parts.add(s);
        walk.leg = new Places.Leg();
        List<Places.Item> chain = new ArrayList<>();
        chain.add(before ? ride : walk); chain.add(it); chain.add(before ? walk : ride);
        Places.nameAtStations(chain, st);
        boolean ok = name.equals(it.at.name);
        System.out.println((ok ? "PASS  " : "FAIL  ") + what + (ok ? "" : "  got " + it.at.name));
        if (!ok) failed++;
    }

    public static void main(String[] args) throws Exception {
        String u = Places.UNKNOWN;
        Stations st = stations(feed("A", "Market", 0, "Mill", 60));
        check("at a station", stay(u, "", 7, 10), st, "Market", "station");
        check("of two the closest", stay(u, "", 35, 10), st, "Mill", "station");
        check("49 m", stay(u, "", -49, 10), st, "Market", "station");
        check("51 m", stay(u, "", -51, 10), st, u, "");
        check("closest across feeds", stay(u, "", 10, 10), stations(feed("A", "Market", 0), feed("B", "Bridge", 12)), "Bridge", "station");
        check("points too far apart", stay(u, "", 7, 121), st, u, "");
        check("own name stays", stay("Grandma", "own", 0, 10), st, "Grandma", "own");
        check("shop stays", stay("Penny", "shop=supermarket", 0, 10), st, "Penny", "shop=supermarket");
        check("30 minutes", lasting(30 * 60_000L), st, "Market", "station");
        check("longer than 30 minutes", lasting(30 * 60_000L + 1), st, u, "");
        check("no list", stay(u, "", 0, 10), new Stations(), u, "");
        String kiosk = "Kiosk", shop = "kiosk";
        beside("a transit ride ended here", stay(kiosk, shop, 5, 10), st, Seg.TRANSIT, 0, true, "Market");
        beside("a transit ride starts here", stay(kiosk, shop, 5, 10), st, Seg.TRANSIT, 0, false, "Market");
        beside("the ride used another station", stay(kiosk, shop, 5, 10), st, Seg.TRANSIT, 60, true, kiosk);
        beside("a drive ended here", stay(kiosk, shop, 5, 10), st, Seg.DRIVE, 0, true, kiosk);
        beside("own name beside a ride", stay("Grandma", "own", 5, 10), st, Seg.TRANSIT, 0, true, "Grandma");
        System.exit(failed == 0 ? 0 : 1);
    }
}
