package de.ggvalueinc.thru;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The place names of one large map package, sorted into cells in a file beside it, so that a
 * lookup reads a few kilobytes instead of the package. Plain Java, testable without Android.
 *
 * <p>The file: version, size and date of the package it was made from, the number of cells,
 * then key, position and length of each cell in ascending order, then the places.</p>
 */
final class PlaceIndex {

    interface Sink { void place(Places.Place p) throws IOException; }

    /** Edge of a cell in degrees, about 1.1 km from north to south. */
    private static final double STEP = 0.01;
    private static final int VERSION = 1;
    private static final int HEAD = 24, ENTRY = 16;
    /** Cells kept in memory; a day touches a few dozen. */
    private static final int CACHED = 64;

    private final File file;
    private final long[] keys;
    private final int[] at, length;
    private final Map<Long, List<Places.Place>> cache =
            new LinkedHashMap<Long, List<Places.Place>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, List<Places.Place>> e) {
                    return size() > CACHED;
                }
            };

    private PlaceIndex(File file, long[] keys, int[] at, int[] length) {
        this.file = file; this.keys = keys; this.at = at; this.length = length;
    }

    private static int cell(double degrees) { return (int) Math.floor(degrees / STEP); }
    private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    /** The index of this package, or null if there is none or it belongs to another version of it. */
    static PlaceIndex open(File index, File pack) {
        if (!index.exists()) return null;
        try (RandomAccessFile f = new RandomAccessFile(index, "r")) {
            if (f.readInt() != VERSION || f.readLong() != pack.length() || f.readLong() != pack.lastModified()) return null;
            int n = f.readInt();
            if (n < 0 || HEAD + (long) n * ENTRY > f.length()) return null;
            byte[] b = new byte[n * ENTRY];
            f.readFully(b);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            long[] keys = new long[n];
            int[] at = new int[n], length = new int[n];
            for (int i = 0; i < n; i++) { keys[i] = in.readLong(); at[i] = in.readInt(); length[i] = in.readInt(); }
            return new PlaceIndex(index, keys, at, length);
        } catch (IOException e) {
            return null;
        }
    }

    /** Reads the places of the package once and writes the index; returns their number. */
    static int build(File pack, File index) throws IOException {
        long size = pack.length(), date = pack.lastModified();
        TreeMap<Long, ByteArrayOutputStream> cells = new TreeMap<>();
        int[] n = {0};
        read(pack, p -> {
            long k = key(cell(p.lat), cell(p.lon));
            ByteArrayOutputStream c = cells.get(k);
            if (c == null) cells.put(k, c = new ByteArrayOutputStream(256));
            DataOutputStream d = new DataOutputStream(c);
            d.writeDouble(p.lat); d.writeDouble(p.lon); d.writeUTF(p.kind); d.writeUTF(p.name);
            n[0]++;
        });
        File tmp = new File(index.getPath() + ".part");
        try {
            try (FileOutputStream raw = new FileOutputStream(tmp)) {
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw, 65536));
                out.writeInt(VERSION); out.writeLong(size); out.writeLong(date); out.writeInt(cells.size());
                int at = HEAD + cells.size() * ENTRY;
                for (Map.Entry<Long, ByteArrayOutputStream> c : cells.entrySet()) {
                    out.writeLong(c.getKey()); out.writeInt(at); out.writeInt(c.getValue().size());
                    at += c.getValue().size();
                }
                for (ByteArrayOutputStream c : cells.values()) c.writeTo(out);
                out.flush();
                raw.getFD().sync();
            }
            if (!tmp.renameTo(index)) throw new IOException("not stored");
        } finally {
            tmp.delete();
        }
        return n[0];
    }

    /** Adds the places of all cells within {@code metres}; the caller measures the distance. */
    synchronized void near(double lat, double lon, double metres, List<Places.Place> out) {
        double dLat = metres / 111000.0, dLon = dLat / Math.max(0.05, Math.cos(Math.toRadians(lat)));
        for (int x = cell(lat - dLat); x <= cell(lat + dLat); x++) {
            for (int y = cell(lon - dLon); y <= cell(lon + dLon); y++) out.addAll(places(key(x, y)));
        }
    }

    private List<Places.Place> places(long key) {
        List<Places.Place> out = cache.get(key);
        if (out != null) return out;
        out = new ArrayList<>();
        int i = Arrays.binarySearch(keys, key);
        if (i >= 0) {
            try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
                byte[] b = new byte[length[i]];
                f.seek(at[i]);
                f.readFully(b);
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
                while (in.available() > 0) {
                    Places.Place p = new Places.Place();
                    p.lat = in.readDouble(); p.lon = in.readDouble(); p.kind = in.readUTF(); p.name = in.readUTF();
                    out.add(p);
                }
            } catch (IOException e) {
                Log.w("PLACE", "index " + file.getName() + " not readable: " + e);
            }
        }
        cache.put(key, out);
        return out;
    }

    // ---- Reading a package -------------------------------------------------

    /**
     * All rows of {@code "places":[[lat,lon,"kind","name"],...]}, without holding the package
     * in memory. A row that is not like that ends the list.
     */
    static void read(File pack, Sink sink) throws IOException {
        try (InputStream raw = new FileInputStream(pack)) {
            In in = new In(raw);
            if (!in.seek("\"places\"") || in.skip() != ':' || in.skip() != '[') return;
            for (int ch = in.skip(); ch == '['; ch = in.skip()) {
                Places.Place p = new Places.Place();
                p.lat = in.number();
                p.lon = in.number();
                p.kind = in.text().trim();
                if (in.skip() != ',') throw new IOException("bad place");
                p.name = in.text().trim();
                if (in.skip() != ']') throw new IOException("bad place");
                sink.place(p);
                if (in.skip() != ',') return;
            }
        }
    }

    private static final class In {
        private final InputStream in;
        private final byte[] buf = new byte[65536];
        private int pos, end;

        In(InputStream in) { this.in = in; }

        private int next() throws IOException {
            if (pos == end) {
                end = in.read(buf);
                pos = 0;
                if (end <= 0) { end = 0; return -1; }
            }
            return buf[pos++] & 0xff;
        }

        int skip() throws IOException {
            int ch = next();
            while (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') ch = next();
            return ch;
        }

        /** Moves behind the word, which must not contain its first character except at the end. */
        boolean seek(String word) throws IOException {
            int hit = 0;
            for (int ch = next(); ch != -1; ch = next()) {
                hit = ch == word.charAt(hit) ? hit + 1 : ch == word.charAt(0) ? 1 : 0;
                if (hit == word.length()) return true;
            }
            return false;
        }

        /** A number and the comma behind it. */
        double number() throws IOException {
            StringBuilder b = new StringBuilder(12);
            int ch = skip();
            for (; ch != ',' && ch != -1 && b.length() < 32; ch = next()) b.append((char) ch);
            try {
                if (ch == ',') return Double.parseDouble(b.toString().trim());
            } catch (NumberFormatException ignored) { }
            throw new IOException("bad coordinate " + b);
        }

        String text() throws IOException {
            if (skip() != '"') throw new IOException("bad place");
            ByteArrayOutputStream b = new ByteArrayOutputStream(48);
            for (int ch = next(); ch != '"'; ch = next()) {
                if (ch == -1 || b.size() > 10000) throw new IOException("bad text");
                if (ch != '\\') { b.write(ch); continue; }
                ch = next();
                if (ch == 'u') {
                    StringBuilder u = new StringBuilder(2);
                    // Two in a row may be the halves of one character.
                    u.append(hex());
                    if (Character.isHighSurrogate(u.charAt(0)) && next() == '\\' && next() == 'u') u.append(hex());
                    b.write(u.toString().getBytes("UTF-8"));
                } else {
                    b.write(ch == 'n' || ch == 'r' || ch == 't' || ch == 'b' || ch == 'f' ? ' ' : ch);
                }
            }
            return b.toString("UTF-8");
        }

        private char hex() throws IOException {
            int v = 0;
            for (int i = 0; i < 4; i++) {
                int d = Character.digit(next(), 16);
                if (d < 0) throw new IOException("bad text");
                v = v * 16 + d;
            }
            return (char) v;
        }
    }
}
