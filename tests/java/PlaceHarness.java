import de.ggvalueinc.thru.OwnPlaces;
import de.ggvalueinc.thru.StayNames;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Runs the real {@link OwnPlaces} and {@link StayNames} rules for the place probes, with a
 * text file in place of SQLite. Lines: F id name lat lon radius [source] (favorites), L name
 * lat lon (old name table, newest first), T lat lon (taken mark), S start end lat lon name
 * (names of single stays, newest first). Names are Base64.
 *
 * <p>"list" is what Settings shows (manual only), "all" every area entry, "at" the name of
 * a stay in the same order of precedence as Bridge.nameStops.
 *
 * <p>Usage: PlaceHarness state list | all | add name lat lon radius |
 * name start end lat lon name | del id | at lat lon start end
 */
public class PlaceHarness implements OwnPlaces.Store {

    private final List<OwnPlaces.Entry> favs = new ArrayList<>();
    private final List<String> legacy = new ArrayList<>();
    private final List<String> marks = new ArrayList<>();
    private long nextId = 1;
    private final List<StayNames.Entry> stays = new ArrayList<>();

    private final StayNames.Store stayStore = new StayNames.Store() {
        @Override public List<StayNames.Entry> touching(long start, long end) {
            List<StayNames.Entry> out = new ArrayList<>(stays);
            out.removeIf(e -> e.start >= end || e.end <= start);
            return out;
        }
        @Override public void insert(long start, long end, double lat, double lon, String name) {
            stays.add(0, new StayNames.Entry(-1, start, end, lat, lon, name));
        }
        @Override public void delete(long id) { stays.removeIf(e -> e.id == id); }
    };

    private static String enc(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String s) {
        return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
    }

    private void add(String name, double lat, double lon, int radius, String source) {
        favs.add(new OwnPlaces.Entry(nextId++, name, lat, lon, radius, source));
    }

    @Override public List<OwnPlaces.Entry> entries() { return new ArrayList<>(favs); }

    @Override public void insert(String name, double lat, double lon, int radius) {
        add(name, lat, lon, radius, OwnPlaces.AUTO);
    }

    @Override public void setSource(long id, String source) {
        favs.replaceAll(e -> e.id != id ? e
                : new OwnPlaces.Entry(id, e.name, e.lat, e.lon, e.radius, source));
    }

    private static OwnPlaces.Entry oldRow(String line) {
        String[] f = line.split("\t", -1);
        return new OwnPlaces.Entry(0, dec(f[1]),
                Double.parseDouble(f[2]), Double.parseDouble(f[3]), 0, null);
    }

    @Override public List<OwnPlaces.Entry> legacy() {
        List<OwnPlaces.Entry> out = new ArrayList<>();
        for (String l : legacy) out.add(oldRow(l));
        return out;
    }

    @Override public List<OwnPlaces.Entry> pendingLegacy() {
        List<OwnPlaces.Entry> out = legacy();
        out.removeIf(row -> marks.contains(row.lat + "\t" + row.lon));
        return out;
    }

    @Override public void markLegacy(OwnPlaces.Entry row) { marks.add(row.lat + "\t" + row.lon); }

    public static void main(String[] args) throws Exception {
        Path file = Paths.get(args[0]);
        PlaceHarness s = new PlaceHarness();
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t", -1);
                if (f[0].equals("F")) {
                    long id = Long.parseLong(f[1]);
                    s.favs.add(new OwnPlaces.Entry(id, dec(f[2]), Double.parseDouble(f[3]),
                            Double.parseDouble(f[4]), Integer.parseInt(f[5]),
                            f.length > 6 ? f[6] : null));
                    s.nextId = Math.max(s.nextId, id + 1);
                } else if (f[0].equals("L")) {
                    s.legacy.add(line);
                } else if (f[0].equals("T")) {
                    s.marks.add(f[1] + "\t" + f[2]);
                } else if (f[0].equals("S")) {
                    s.stays.add(new StayNames.Entry(s.stays.size() + 1, Long.parseLong(f[1]),
                            Long.parseLong(f[2]), Double.parseDouble(f[3]),
                            Double.parseDouble(f[4]), dec(f[5])));
                }
            }
        }

        // Like Db: every read and write takes old names over first.
        OwnPlaces.migrate(s);
        String out = "\"ok\"";
        if (args[1].equals("list") || args[1].equals("all")) {
            StringBuilder b = new StringBuilder("[");
            for (OwnPlaces.Entry e : args[1].equals("all") ? s.favs : OwnPlaces.listed(s.favs)) {
                if (b.length() > 1) b.append(',');
                b.append("{\"id\":").append(e.id).append(",\"name\":").append(json(e.name))
                        .append(",\"lat\":").append(e.lat).append(",\"lon\":").append(e.lon)
                        .append(",\"radius\":").append(e.radius)
                        .append(",\"source\":").append(json(e.source))
                        .append(",\"secs\":0,\"visits\":0}");
            }
            out = b.append(']').toString();
        } else if (args[1].equals("add")) {
            s.add(dec(args[2]), Double.parseDouble(args[3]), Double.parseDouble(args[4]),
                    Integer.parseInt(args[5]), OwnPlaces.MANUAL);
        } else if (args[1].equals("name")) {
            StayNames.set(s.stayStore, Long.parseLong(args[2]), Long.parseLong(args[3]),
                    Double.parseDouble(args[4]), Double.parseDouble(args[5]),
                    args.length > 6 ? dec(args[6]) : "");
        } else if (args[1].equals("del")) {
            long id = Long.parseLong(args[2]);
            s.favs.removeIf(e -> e.id == id);
        } else if (args[1].equals("at")) {
            StayNames.Entry stay = StayNames.at(s.stays, Long.parseLong(args[4]), Long.parseLong(args[5]));
            out = json(stay != null ? stay.name : OwnPlaces.nameAt(s.favs, s.legacy(),
                    Double.parseDouble(args[2]), Double.parseDouble(args[3])));
        }

        List<String> lines = new ArrayList<>(s.legacy);
        for (OwnPlaces.Entry e : s.favs) {
            lines.add("F\t" + e.id + "\t" + enc(e.name) + "\t" + e.lat + "\t" + e.lon + "\t"
                    + e.radius + "\t" + e.source);
        }
        for (String m : s.marks) lines.add("T\t" + m);
        for (StayNames.Entry e : s.stays) {
            lines.add("S\t" + e.start + "\t" + e.end + "\t" + e.lat + "\t" + e.lon + "\t" + enc(e.name));
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
        System.out.write(out.getBytes(StandardCharsets.UTF_8));
        System.out.flush();
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
