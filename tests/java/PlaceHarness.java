import de.ggvalueinc.thru.OwnPlaces;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Runs the real {@link OwnPlaces} rules for the place probes, with a text file in place of
 * SQLite. Lines: F id name lat lon radius [source] (favorites), L name lat lon (old name
 * table, newest first), T lat lon (taken mark). Names are Base64.
 *
 * <p>"list" is what Settings shows (manual only), "all" every entry, "at" the name of a stay.
 *
 * <p>Usage: PlaceHarness state list | all | add name lat lon radius | name lat lon name |
 * del id | at lat lon
 */
public class PlaceHarness implements OwnPlaces.Store {

    private final List<OwnPlaces.Entry> favs = new ArrayList<>();
    private final List<String> legacy = new ArrayList<>();
    private final List<String> marks = new ArrayList<>();
    private long nextId = 1;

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

    @Override public void rename(long id, String name) {
        favs.replaceAll(e -> e.id != id ? e
                : new OwnPlaces.Entry(id, name, e.lat, e.lon, e.radius, e.source));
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
            OwnPlaces.name(s, Double.parseDouble(args[2]), Double.parseDouble(args[3]),
                    args.length > 4 ? dec(args[4]) : "");
        } else if (args[1].equals("del")) {
            long id = Long.parseLong(args[2]);
            s.favs.removeIf(e -> e.id == id);
        } else if (args[1].equals("at")) {
            out = json(OwnPlaces.nameAt(s.favs, s.legacy(), Double.parseDouble(args[2]),
                    Double.parseDouble(args[3])));
        }

        List<String> lines = new ArrayList<>(s.legacy);
        for (OwnPlaces.Entry e : s.favs) {
            lines.add("F\t" + e.id + "\t" + enc(e.name) + "\t" + e.lat + "\t" + e.lon + "\t"
                    + e.radius + "\t" + e.source);
        }
        for (String m : s.marks) lines.add("T\t" + m);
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
