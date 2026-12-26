package de.ggvalueinc.thru;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Full backup as one ZIP file: timeline.db, journal.db and every note file.
 * Photos and audio are not part of it; they are large and stay on the phone for now.
 * Notes are small text, so they always travel with the backup.
 */
final class NotesBackup {

    static final String TIMELINE = "timeline.db";
    static final String JOURNAL = "journal.db";
    /** Only note files of places and movements match; no path tricks like "..". */
    static final String NOTE_PATTERN = "journal/(places|movements)/[pm][0-9]+/notes/[^/]+\\.txt";

    /** Result of reading a backup: the two databases as temp files, null when absent. */
    static final class Extracted {
        File timeline;
        File journal;
    }

    private NotesBackup() { }

    /** True when the bytes start with the ZIP signature PK 03 04. */
    static boolean isZip(byte[] d) {
        return d.length > 4 && d[0] == 0x50 && d[1] == 0x4B && d[2] == 0x03 && d[3] == 0x04;
    }

    /** Relative paths (from the files directory) of all note files. */
    static List<String> notes(File filesDir) {
        List<String> out = new ArrayList<>();
        collect(new File(filesDir, "journal"), "journal", out);
        return out;
    }

    private static void collect(File dir, String rel, List<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            String r = rel + "/" + k.getName();
            if (k.isDirectory()) collect(k, r, out);
            else if (r.matches(NOTE_PATTERN)) out.add(r);
        }
    }

    /** Writes the ZIP. The database files must already be checkpointed. */
    static void write(File out, File timeline, File journal, File filesDir, List<String> notes)
            throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out, false))) {
            put(z, TIMELINE, timeline);
            put(z, JOURNAL, journal);
            for (String rel : notes) put(z, rel, new File(filesDir, rel));
        }
    }

    private static void put(ZipOutputStream z, String name, File f) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
        }
        z.closeEntry();
    }

    /**
     * Unpacks a backup. The databases go to temp files in the cache. A note file goes to its
     * place in the files directory, but only when that file does not exist yet.
     */
    static Extracted read(byte[] data, File cache, File filesDir) throws IOException {
        Extracted x = new Extracted();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String name = e.getName();
                if (TIMELINE.equals(name)) {
                    x.timeline = copy(z, new File(cache, "restore-timeline.db"));
                } else if (JOURNAL.equals(name)) {
                    x.journal = copy(z, new File(cache, "restore-journal.db"));
                } else if (name.matches(NOTE_PATTERN)) {
                    File f = new File(filesDir, name);
                    if (!f.exists()) {
                        f.getParentFile().mkdirs();
                        copy(z, f);
                    }
                }
                z.closeEntry();
            }
        }
        return x;
    }

    private static File copy(ZipInputStream z, File f) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f, false)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
        }
        return f;
    }

    static byte[] bytes(File f) throws IOException {
        return Files.readAllBytes(f.toPath());
    }
}
