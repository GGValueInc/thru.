package de.ggvalueinc.thru;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Public transport stations: the lists in the APK and newer ones from the map packages,
 * see {@link Packs#stations}. {@code tools/build_stations.py}
 * builds the lists and describes the format. Lookup only, no network. No Android
 * dependency, so the matching can be checked on the JVM.
 */
public final class Stations {

    /** Where stations come from: one timetable feed in the state of one download. */
    public static final class Feed {
        public final String source, name, licence, licenceUrl;
        /** Day of the download, "" unless the list names it. */
        public final String retrieved;
        /** Further credit, "" unless the list names it. */
        public final String note;
        final TimeZone zone;
        // Ids are only unique within a feed, and change with every download of it.
        private final Map<String, Station> stations = new HashMap<>();
        private final Map<String, Line> lines = new HashMap<>();
        private final Map<Long, List<Platform>> grid = new HashMap<>();

        Feed(String source, String name, String licence, String licenceUrl, String zone,
             String retrieved, String note) {
            this.source = source; this.name = name;
            this.licence = licence; this.licenceUrl = licenceUrl;
            this.retrieved = retrieved; this.note = note;
            this.zone = TimeZone.getTimeZone(zone);
        }
    }

    public static final class Station {
        public final String id, name;
        final Feed feed;
        final String[] lines;
        final List<Platform> platforms = new ArrayList<>();
        private Place place;
        Station(Feed feed, String id, String name, String[] lines) {
            this.feed = feed; this.id = id; this.name = name; this.lines = lines;
            place = new Place(this);
        }
    }

    /**
     * What a passenger calls one station. The feeds split a railway station into its hall, the
     * S-Bahn tunnel, the subway, tram and bus stops; here they are one place with one name and
     * the lines of all of them. Any other station is a place of its own.
     */
    public static final class Place {
        public final String name;
        final List<Station> stations = new ArrayList<>(1);
        /** Trains or the S-Bahn stop here. */
        boolean railway;
        Place(Station lead) { name = lead.name; stations.add(lead); }
    }

    /** How a ride moved, to tell the kinds of transport apart. */
    static final class Pace {
        final double metres, mean, meanWithoutSilence, top;

        /**
         * @param metres  straight line from start to end
         * @param ms      duration, waiting before a first late fix included
         * @param silence longest time without a fix
         * @param top     speed reported by two fixes in a row
         */
        Pace(double metres, long ms, long silence, double top) {
            this.metres = metres;
            this.top = top;
            mean = ms > 0 ? metres * 1000 / ms : 0;
            meanWithoutSilence = ms > silence ? metres * 1000 / (ms - silence) : Double.MAX_VALUE;
        }

        /** Whether that kind of line can have moved like this; in doubt it can. */
        boolean fits(int kind) {
            if (kind >= TOP.length) return true;
            if (top > TOP[kind]) return false;
            if (metres < 2000) return true;     // one stop: every kind is about as fast
            return mean <= FASTEST[kind] && meanWithoutSilence >= (metres < 5000 ? SLOWEST : SLOWEST_FAR)[kind];
        }

        /** How far the ride is from the usual speed of that kind: 0 up to a factor of 1.5 and up to 2 km, see {@link #fits}. */
        double oddity(int kind) {
            if (kind >= USUAL.length || mean <= 0 || metres < 2000) return 0;
            double off = Math.abs(Math.log(mean / USUAL[kind][metres < 5000 ? 0 : metres < 15000 ? 1 : 2]));
            return off <= Math.log(1.5) ? 0 : off;
        }

        /** Medians up to 5 and 15 km and beyond, taken like the limits below. */
        private static final double[][] USUAL = {
                {7.6, 7.5, 7.5}, {11.9, 12.4, 12.6}, {4.2, 4.4, 4.4}, {5.8, 7.5, 9.4}, {11.6, 12.7, 16.2}};

        // Subway, S-Bahn, tram, bus, train, in m/s. Means over the straight line, halts
        // included, from the timetables of Bavaria: about the outermost 0.1 to 1 % of the trips
        // lie beyond. Trains have no useful upper limit.
        private static final double[] FASTEST = {13, 30, 10, 21, 99};
        private static final double[] SLOWEST = {2.6, 3.5, 1.6, 1.1, 3.0};
        private static final double[] SLOWEST_FAR = {3.6, 4.5, 2.4, 1.9, 5.0};
        /** Built for 80, 140, 70 to 80 and 100 km/h; some room for the error of a fix. */
        private static final double[] TOP = {25, 42, 25, 31, 99};
    }

    private static final class Line implements Comparable<Line> {
        /** In the order several of them are named. */
        private static final List<String> KINDS = Arrays.asList(
                "1", "109", "0", "3", "2", "4", "6", "7", "12");
        private static final String[] LABELS = {
                "Subway", "S-Bahn", "Tram", "Bus", "Train", "Ferry", "Cable car", "Funicular", "Monorail"};

        final int kind;         // index into LABELS, -1 if unknown
        final String name;
        final int hours;        // bit 0 = midnight to 1 am
        Line(String type, String name, int hours) {
            this.kind = KINDS.indexOf(type); this.name = name; this.hours = hours;
        }

        String label() { return (LABELS[kind] + " " + name).trim(); }

        /** By kind, then by number: 8 before 36 before N1. */
        @Override public int compareTo(Line o) {
            if (kind != o.kind) return kind - o.kind;
            String a = digits(name), b = digits(o.name);
            if (a.isEmpty() != b.isEmpty()) return a.isEmpty() ? 1 : -1;
            if (a.length() != b.length()) return a.length() - b.length();
            int c = a.compareTo(b);
            return c != 0 ? c : name.compareTo(o.name);
        }

        private static String digits(String s) {
            int i = 0;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
            return s.substring(0, i);
        }
    }

    /** A station near a point, with its closest platform and the distance to it. */
    public static final class Hit {
        public final Station station;
        /** The place it belongs to; its name is the one to show. */
        public final Place place;
        public final double dist, lat, lon;
        /** The distance as a share of the one allowed, 0 to 1. */
        final double share;
        Hit(Platform p, double dist, double share) {
            this.share = share;
            station = p.station; place = station.place;
            lat = p.lat; lon = p.lon; this.dist = dist;
        }
    }

    /** Where the app reads its lists from; the files are opened on first use only. */
    public interface Source { List<InputStream> open() throws IOException; }

    private static final class Platform {
        final Station station;
        final double lat, lon;
        Platform(Station s, double lat, double lon) { station = s; this.lat = lat; this.lon = lon; }
    }

    /** Indexes into {@link Line#LABELS}. */
    private static final int S_BAHN = 1, TRAIN = 4;
    /** Grid cell in degrees: 1.1 km north-south, about 700 m east-west. */
    private static final double CELL = 0.01;
    /** First line of a list, followed by its version. A new format gets a new number. */
    private static final String HEAD = "# thru stations 1 ";

    private static Source source;
    private static Stations current;
    private static volatile int generation;

    private final Map<String, Feed> feeds = new LinkedHashMap<>();
    private volatile boolean grouped;

    public static synchronized void setSource(Source s) { source = s; reload(); }

    /** A list was added, replaced or removed: read them again on next use. */
    public static synchronized void reload() { current = null; generation++; }

    /** Changes with every reload, for caches that hold hints. */
    public static int generation() { return generation; }

    /** The stations of all lists; without any no ride is transit. */
    public static synchronized Stations current() {
        if (current == null) {
            current = new Stations();
            try {
                if (source != null) for (InputStream in : source.open()) {
                    try {
                        current.read(in);
                    } catch (IOException e) {       // the other lists still count
                        Log.w("STATIONS", "list skipped: " + e);
                    }
                }
            } catch (IOException e) {
                Log.w("STATIONS", "load failed: " + e);
            }
        }
        return current;
    }

    /**
     * Version of a list, or null if the file is cut off, altered or no list at all: the
     * version is the start of the SHA-256 of everything after the first line.
     */
    public static String version(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            for (int c; head.size() < 100 && (c = in.read()) >= 0 && c != '\n'; ) head.write(c);
            String line = head.toString("UTF-8");
            if (!line.startsWith(HEAD)) return null;
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : sha.digest()) hex.append(String.format("%02x", b & 0xff));
            String version = line.substring(HEAD.length());
            return version.length() == 16 && hex.toString().startsWith(version) ? version : null;
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        } finally {
            in.close();
        }
    }

    /** Newest day of download, "2026-12-31", and newest period, "20261213-20271211", in a list; "" without. */
    private static String[] age(InputStream in) throws IOException {
        String[] newest = {"", ""};
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (!line.startsWith("S\t")) continue;
                String[] f = line.split("\t");
                if (f.length >= 7 && f[5].compareTo(newest[1]) > 0) newest[1] = f[5];
                if (f.length >= 8 && f[7].compareTo(newest[0]) > 0) newest[0] = f[7];
            }
        }
        return newest;
    }

    /**
     * Whether list a is older than list b: by the day the feeds were downloaded, or, if one
     * list does not name it or both name the same, by the timetable period. The period alone does not tell: one
     * source names a whole year, another the next 30 days. Equal age is not older.
     */
    static boolean older(InputStream a, InputStream b) throws IOException {
        String[] x = age(a), y = age(b);
        int i = x[0].isEmpty() || y[0].isEmpty() || x[0].equals(y[0]) ? 1 : 0;
        return x[i].compareTo(y[i]) < 0;
    }

    public Collection<Feed> feeds() { return feeds.values(); }

    public int size() {
        int n = 0;
        for (Feed f : feeds.values()) n += f.stations.size();
        return n;
    }

    /** Adds one list. Broken lines are skipped; a station in two packages counts once. */
    public void read(InputStream in) throws IOException {
        Feed feed = null;
        grouped = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = line.split("\t");
                try {
                    if (f[0].equals("S") && f.length >= 7) {
                        // Lists of the same download share a feed, so that a ride across
                        // the border of two areas has both ends in it. An older list next
                        // to a newer one stays apart: the same id is another station there.
                        String day = f.length > 7 ? f[7] : "";
                        String key = f[1] + "\t" + f[5] + "\t" + day;
                        feed = feeds.get(key);
                        if (feed == null) feeds.put(key, feed = new Feed(f[1], f[2], f[3], f[4], f[6],
                                day, f.length > 8 ? f[8] : ""));
                    } else if (feed != null && f[0].equals("L") && f.length >= 5) {
                        feed.lines.put(f[1], new Line(f[2], f[3], Integer.parseInt(f[4], 16)));
                    } else if (feed != null && f[0].equals("H") && f.length >= 6
                            && !feed.stations.containsKey(f[1])) {
                        addStation(feed, f);
                    }
                } catch (NumberFormatException ignored) { }
            }
        }
    }

    private static void addStation(Feed feed, String[] f) {
        Station s = new Station(feed, f[1], f[2], f[3].split(","));
        List<Platform> ps = s.platforms;
        for (int i = 4; i + 1 < f.length; i += 2) {
            ps.add(new Platform(s, Double.parseDouble(f[i]), Double.parseDouble(f[i + 1])));
        }
        feed.stations.put(s.id, s);
        for (Platform p : ps) {
            long k = key(cell(p.lat), cell(p.lon));
            List<Platform> l = feed.grid.get(k);
            if (l == null) feed.grid.put(k, l = new ArrayList<>());
            l.add(p);
        }
    }

    /**
     * Longest way between a platform of a railway station and a stop that is part of it. The
     * stops that match by name get rare up to here and stay as rare beyond it, where they are
     * other stops of the same town.
     */
    private static final double PLACE_M = 200;
    private static final java.util.regex.Pattern MARK =
            java.util.regex.Pattern.compile("(haupt|bus)?bahnhof|hbf|bhf|bf|zob|rob");
    private static final List<String> SIDES = Arrays.asList(
            "nord", "süd", "ost", "west", "nordseite", "südseite", "ostseite", "westseite", "vorplatz");
    /** The stop where a road to the station branches off is not at the station. */
    private static final List<String> JUNCTION = Arrays.asList("abzw", "abzweig", "abzweigung", "abz");

    /** The name without the word for station, its sides and anything in brackets. */
    private static final class Core {
        private static final java.util.regex.Pattern BRACKETS = java.util.regex.Pattern.compile("\\([^)]*\\)?");
        private static final java.util.regex.Pattern GAPS = java.util.regex.Pattern.compile("[^0-9a-zäöüß]+");
        final java.util.Set<String> words = new java.util.HashSet<>();
        boolean marked, main, junction;

        Core(String name) {
            String bare = BRACKETS.matcher(name.toLowerCase(java.util.Locale.GERMAN)).replaceAll(" ");
            for (String w : GAPS.split(bare)) {
                if (w.isEmpty()) continue;
                boolean mark = MARK.matcher(w).matches();
                marked |= mark || w.endsWith("bahnhof");
                main |= w.equals("hbf") || w.equals("hauptbahnhof");
                junction |= JUNCTION.contains(w);
                if (!mark && !SIDES.contains(w)) words.add(w);
            }
        }

        /**
         * Same name, or a stop that calls itself station and leaves out or adds a word:
         * "München Hbf" and "Hauptbahnhof Süd", "Pasing" and "Pasing Bf. Nord". Two main
         * stations this close are one, whatever else the names say: "HBF Süd/Arcaden".
         */
        boolean sameAs(Core stop) {
            if (stop.junction) return false;
            if (main && stop.main) return true;
            if (words.equals(stop.words)) return stop.marked || !words.isEmpty();
            return stop.marked && (words.containsAll(stop.words) || stop.words.containsAll(words));
        }
    }

    /**
     * Gathers the stops around every railway station into one {@link Place}. The feeds do not
     * say what belongs together. The station with the most train lines comes first and gives the
     * name; distances are taken from its platforms only, so that no chain of stops can grow.
     */
    private synchronized void group() {
        if (grouped) return;
        final Map<Station, Integer> rail = new HashMap<>();
        for (Feed f : feeds.values()) {
            boolean trainsHere = false;
            for (Line l : f.lines.values()) trainsHere |= l.kind == TRAIN || l.kind == S_BAHN;
            for (Station s : f.stations.values()) {
                // Another list was read since: start over.
                if (s.place.stations.size() > 1 || s.place.stations.get(0) != s) s.place = new Place(s);
                if (!trainsHere) continue;
                int trains = 0;
                boolean any = false;
                for (String id : s.lines) {
                    Line l = f.lines.get(id);
                    if (l == null) continue;
                    if (l.kind == TRAIN) trains++;
                    any |= l.kind == TRAIN || l.kind == S_BAHN;
                }
                if (any) rail.put(s, trains * 1000 + s.lines.length);
            }
        }
        List<Station> leads = new ArrayList<>(rail.keySet());
        java.util.Collections.sort(leads, new java.util.Comparator<Station>() {
            public int compare(Station a, Station b) {
                int d = rail.get(b) - rail.get(a);
                return d != 0 ? d : a.id.compareTo(b.id);
            }
        });
        java.util.Set<Station> taken = new java.util.HashSet<>();
        Map<Station, Core> cores = new HashMap<>();
        for (Station lead : leads) {
            if (!taken.add(lead)) continue;
            lead.place.railway = true;
            Core core = new Core(lead.name);
            for (Platform p : lead.platforms) {
                int x0 = cell(p.lat - 0.002), x1 = cell(p.lat + 0.002);    // 222 m, and 200 m up to 55 degrees north
                int y0 = cell(p.lon - 0.0032), y1 = cell(p.lon + 0.0032);
                for (Feed f : feeds.values()) for (int i = x0; i <= x1; i++) for (int j = y0; j <= y1; j++) {
                    List<Platform> l = f.grid.get(key(i, j));
                    if (l == null) continue;
                    for (Platform q : l) {
                        if (Math.abs(p.lat - q.lat) > 0.002 || taken.contains(q.station)
                                || Seg.dist(p.lat, p.lon, q.lat, q.lon) > PLACE_M) continue;
                        Core c = cores.get(q.station);
                        if (c == null) cores.put(q.station, c = new Core(q.station.name));
                        if (!core.sameAs(c)) continue;
                        taken.add(q.station);
                        lead.place.stations.add(q.station);
                        q.station.place = lead.place;
                    }
                }
            }
        }
        grouped = true;
    }

    /**
     * Closest station within max metres (at most 500) by feed. A bus stop in front of a
     * railway station must not hide it: buses and trains come from different feeds.
     */
    public Map<Feed, Hit> near(double lat, double lon, double max) {
        group();
        Map<Feed, Hit> out = new LinkedHashMap<>();
        for (Feed feed : feeds.values()) {
            Hit h = closest(feed, lat, lon, max, false);
            if (h != null) out.put(feed, h);
        }
        return out;
    }

    /**
     * Where a ride may start or end: the closest railway station within maxRailway metres,
     * under the key "railway", and by feed the closest station within max. One does not hide the
     * other, as the stop on the square can be closer than the platform in the hall.
     */
    Map<Object, Hit> ends(double lat, double lon, double max, double maxRailway) {
        Map<Object, Hit> out = new LinkedHashMap<Object, Hit>(near(lat, lon, max));
        Hit best = null;
        for (Feed feed : feeds.values()) {
            Hit h = closest(feed, lat, lon, maxRailway, true);
            if (h != null && (best == null || h.dist < best.dist)) best = h;
        }
        if (best != null) out.put("railway", best);
        return out;
    }

    private static Hit closest(Feed feed, double lat, double lon, double max, boolean railway) {
        int x = cell(lat), y = cell(lon);
        Platform best = null;
        double bestD = Math.min(max, 500);
        for (int i = x - 1; i <= x + 1; i++) {
            for (int j = y - 1; j <= y + 1; j++) {
                List<Platform> l = feed.grid.get(key(i, j));
                if (l == null) continue;
                for (Platform p : l) {
                    if (railway && !p.station.place.railway) continue;
                    double d = Seg.dist(lat, lon, p.lat, p.lon);
                    if (d <= bestD) { bestD = d; best = p; }
                }
            }
        }
        return best == null ? null : new Hit(best, bestD, bestD / Math.min(max, 500));
    }

    /** {@link #between(Map, Map, long, long, Pace)} for a ride of which only the ends are known. */
    public static String between(Map<?, Hit> from, Map<?, Hit> to, long start, long end) {
        return between(from, to, start, end, null);
    }

    /** So many lines are named at most. */
    private static final int NAMED = 2;

    /**
     * The lines of the destination that also stop at the start and run at that time, at most
     * two of them: "Subway U3", "Bus 36 / 94", of two kinds "Tram 8 / Bus 36". The start alone
     * says nothing about the kind, a big station has them all. Kinds that do not move like this
     * ride are left out. Null if there is no line.
     */
    static String between(Map<?, Hit> from, Map<?, Hit> to, long start, long end, Pace pace) {
        TreeMap<Line, Integer> found = new TreeMap<>();
        for (Hit b : to.values()) for (Hit a : from.values()) common(a, b, start, end, found);
        if (found.isEmpty()) return null;
        int kind = -1;
        StringBuilder sb = new StringBuilder();
        for (Line l : likeliest(found, pace)) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(l.kind == kind ? l.name : l.label());     // each kind is named once
            kind = l.kind;
        }
        return sb.toString();
    }

    /**
     * The lines to name, by kind and number. The likeliest are those that run in every hour of
     * the ride, then those with a number of their own: "20/29" stands for trips that change
     * from tram 20 to 29. Then the kinds that usually move about as fast count, and last the
     * order of kind and number, as low numbers are mostly the main lines.
     *
     * @param lines with the hours of the ride in which each does not run
     */
    private static TreeSet<Line> likeliest(final Map<Line, Integer> lines, final Pace pace) {
        List<Line> fit = new ArrayList<>();
        for (Line l : lines.keySet()) if (pace == null || pace.fits(l.kind)) fit.add(l);
        if (fit.isEmpty()) fit.addAll(lines.keySet());
        java.util.Collections.sort(fit, new java.util.Comparator<Line>() {
            public int compare(Line a, Line b) {
                int c = Boolean.compare(lines.get(a) != 0, lines.get(b) != 0);
                if (c == 0) c = Boolean.compare(a.name.contains("/"), b.name.contains("/"));
                if (c == 0 && pace != null) c = Double.compare(pace.oddity(a.kind), pace.oddity(b.kind));
                return c != 0 ? c : a.compareTo(b);
            }
        });
        return new TreeSet<>(fit.subList(0, Math.min(NAMED, fit.size())));
    }

    /** The two stations such a line connects, of several the closest pair; or null. */
    static Hit[] pair(Map<?, Hit> from, Map<?, Hit> to, long start, long end) {
        Hit[] best = null;
        for (Hit a : from.values()) for (Hit b : to.values()) {
            Map<Line, Integer> lines = new TreeMap<>();
            common(a, b, start, end, lines);
            if (lines.isEmpty()) continue;
            if (best == null || a.dist + b.dist < best[0].dist + best[1].dist) best = new Hit[]{a, b};
        }
        return best;
    }

    /** Adds the lines from a to b, each with a bit for every hour of the ride in which it does not run. */
    private static void common(Hit a, Hit b, long start, long end, Map<Line, Integer> out) {
        if (a.place == b.place) return;
        for (Station t : b.place.stations) for (Station s : a.place.stations) {
            if (s.feed != t.feed) continue;             // line ids are only unique within a feed
            int first = hour(start, t.feed.zone), last = hour(end, t.feed.zone);
            int hours = 1 << first | 1 << last, all = hours;
            for (int h = first; h != last; h = (h + 1) % 24) all |= 1 << h;
            List<String> there = Arrays.asList(s.lines);
            for (String id : t.lines) {
                Line l = t.feed.lines.get(id);
                if (l == null || l.kind < 0 || (l.hours & hours) == 0 || !there.contains(id)) continue;
                Integer missing = out.get(l);       // the feed may list one line in parts
                out.put(l, (missing == null ? all : missing) & ~l.hours);
            }
        }
    }

    private static int hour(long ts, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(ts);
        return c.get(Calendar.HOUR_OF_DAY);
    }

    private static int cell(double deg) { return (int) Math.floor(deg / CELL); }

    private static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }
}
