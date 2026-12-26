package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/** Names, copying, capture time and target row of imported files. */
public class JournalImportTest {

    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    static class Index implements JournalImport.Index {
        final List<JournalPaths.Media> rows = new ArrayList<>();
        boolean full;
        public List<JournalPaths.Media> all() { return rows; }
        public void add(JournalPaths.Media m) {
            if (full) throw new IllegalStateException("database or disk is full");
            m.id = rows.size() + 1;
            rows.add(m);
        }
    }

    static JournalPaths.Row row(String type, long start, long end, double lat, double lon) {
        JournalPaths.Row r = new JournalPaths.Row();
        r.type = type; r.start = start; r.end = end; r.lat = lat; r.lon = lon;
        return r;
    }

    static File staged(File cache, String content) throws IOException {
        return JournalImport.stage(new ByteArrayInputStream(content.getBytes("UTF-8")), cache);
    }

    static String read(File files, JournalPaths.Media m) throws IOException {
        return new String(Files.readAllBytes(new File(files, m.path).toPath()), "UTF-8");
    }

    static int count(File dir) {
        File[] list = dir.listFiles();
        if (list == null) return 0;
        int n = 0;
        for (File f : list) n += f.isDirectory() ? count(f) : 1;
        return n;
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"));
        File base = Files.createTempDirectory("journal-import").toFile();
        File cache = new File(base, "cache"), files = new File(base, "files");
        cache.mkdirs();
        files.mkdirs();

        // Types
        check("jpeg becomes jpg", "jpg".equals(JournalImport.extension("image", "image/jpeg", "a.PNG")));
        check("four audio types", "m4a".equals(JournalImport.extension("audio", "audio/mp4", null))
                && "mp3".equals(JournalImport.extension("audio", "audio/mpeg", null))
                && "ogg".equals(JournalImport.extension("audio", "application/ogg", null))
                && "wav".equals(JournalImport.extension("audio", "audio/x-wav", null)));
        check("unknown mime falls back to the suffix",
                "mp3".equals(JournalImport.extension("audio", "application/octet-stream", "x.MP3")));
        check("wrong kind is refused", JournalImport.extension("image", "audio/mpeg", "x.mp3") == null
                && JournalImport.extension("audio", "video/mp4", "x.mp4") == null
                && JournalImport.extension("image", null, "../x") == null);

        // Capture time
        long winter = 1765973112000L;      // 2025-12-17 13:05:12 in Berlin
        check("EXIF time in the phone zone", JournalImport.exifTime("2025:12:17 13:05:12", null) == winter);
        check("EXIF offset wins", JournalImport.exifTime("2025:12:17 12:05:12", "+00:00") == winter);
        check("empty or broken EXIF is unusable", JournalImport.exifTime(null, null) == -1
                && JournalImport.exifTime("0000:00:00 00:00:00", null) == -1
                && JournalImport.exifTime("    :  :     :  :  ", null) == -1
                && JournalImport.exifTime("2025:12:17", null) == -1);
        check("EXIF before file date", JournalImport.chooseTime(winter, 5000, 9000) == winter);
        check("no EXIF: file date", JournalImport.chooseTime(-1, 5000, 9000) == 5000);
        check("neither: now", JournalImport.chooseTime(-1, 0, 9000) == 9000);

        // Copy and name
        Index index = new Index();
        long day = 1798200000000L;
        JournalPaths.Row home = row("place", day, day + 600000, 48.45, 12.35);
        JournalPaths.Media a = JournalImport.store(index, files, staged(cache, "one"), home, "image", "jpg", winter);
        check("file lies in the place folder",
                a.path.equals("journal/places/" + a.ownerId + "/images/20251217-130512.jpg"));
        check("copy has the content", read(files, a).equals("one"));
        JournalPaths.Media b = JournalImport.store(index, files, staged(cache, "two"), home, "image", "jpg", winter);
        check("same second gets -2", b.path.endsWith("/20251217-130512-2.jpg"));
        check("first file is not overwritten", read(files, a).equals("one") && read(files, b).equals("two"));
        check("staged files are moved away", count(cache) == 0);

        // Target: the tapped row, never the capture time
        check("time is stored as capture time", a.created == winter && a.kind.equals("image"));
        check("anchor is the tapped row", a.anchorTs == home.mid() && a.lat == home.lat);
        check("shown on the tapped stop", JournalPaths.of(index.all(), home).size() == 2);
        JournalPaths.Row leg = row("movement", day + 700000, day + 900000, 0, 0);
        JournalPaths.Media c = JournalImport.store(index, files, staged(cache, "note"), leg, "audio", "mp3", winter);
        check("audio lies in the movement folder",
                c.path.equals("journal/movements/" + c.ownerId + "/audio/20251217-130512.mp3"));
        check("shown on the tapped movement only", JournalPaths.of(index.all(), leg).size() == 1
                && JournalPaths.of(index.all(), home).size() == 2);

        // Failures leave nothing behind
        int before = count(files);
        boolean threw = false;
        try {
            JournalImport.stage(new InputStream() {
                int n;
                public int read() throws IOException {
                    if (n++ < 100) return 1;
                    throw new IOException("write failed: ENOSPC");
                }
            }, cache);
        } catch (IOException e) { threw = true; }
        check("broken read leaves no part file", threw && count(cache) == 0);
        threw = false;
        try { staged(cache, ""); } catch (IOException e) { threw = true; }
        check("empty file is refused", threw && count(cache) == 0);

        index.full = true;
        threw = false;
        JournalPaths.Row far = row("place", day, day + 1000, 49.0, 12.0);
        File s = staged(cache, "x");
        try { JournalImport.store(index, files, s, far, "image", "jpg", winter); }
        catch (IllegalStateException e) { threw = true; }
        check("failed insert removes the copy", threw && count(files) == before && index.rows.size() == 3);
        check("and its empty folders", !new File(files, "journal/places/p" + far.mid()).exists());
        threw = false;
        try { JournalImport.store(index, files, staged(cache, "x"), home, "image", "jpg", winter); }
        catch (IllegalStateException e) { threw = true; }
        check("failed insert keeps the older files",
                threw && read(files, a).equals("one") && count(files) == before);
        index.full = false;
        threw = false;
        try { JournalImport.store(index, files, new File(cache, "gone"), home, "image", "jpg", winter); }
        catch (IOException e) { threw = true; }
        check("missing source adds no entry", threw && index.rows.size() == 3 && count(files) == before);

        System.out.println(failed == 0 ? "ALL PASSED" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
