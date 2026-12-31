package de.ggvalueinc.thru;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Full backup as one ZIP file: timeline.db, journal.db and every photo, audio and note
 * file of the journal under its relative path. Files are streamed in both directions,
 * because photos can make the backup larger than the memory of the app.
 */
final class NotesBackup {

    static final String TIMELINE = "timeline.db";
    static final String JOURNAL = "journal.db";
    /**
     * Photos, audio and notes of places and movements; no path tricks like "..". The
     * extension stays open, because imported files keep their own (png, mp3, ...).
     */
    static final String FILE_PATTERN =
            "journal/(places|movements)/[pm][0-9]+/(images|audio|notes)/[^/.]+\\.[A-Za-z0-9]{2,5}";
    /** Ending of a file that is still being written; the second dot keeps it out of the pattern. */
    private static final String PART = ".part";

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

    /** Relative paths (from the files directory) of all photo, audio and note files. */
    static List<String> files(File filesDir) {
        List<String> out = new ArrayList<>();
        // Rohdatenprotokoll (fixes.csv, drops.csv) und App-Log liegen direkt im
        // Dateiordner, nicht unter journal/; sie gehoeren in ein vollstaendiges Backup.
        for (String top : new String[]{"timeline.log", "fixes.csv", "drops.csv"}) {
            if (new File(filesDir, top).isFile()) out.add(top);
        }
        collect(new File(filesDir, "journal"), "journal", out);
        return out;
    }

    private static void collect(File dir, String rel, List<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            String r = rel + "/" + k.getName();
            if (k.isDirectory()) collect(k, r, out);
            else if (r.matches(FILE_PATTERN)) out.add(r);
        }
    }

    /**
     * Writes the ZIP and returns the relative paths of the journal files in it. The database
     * files must already be checkpointed. The ZIP appears under its name only when complete.
     */
    static List<String> write(File out, File timeline, File journal, File filesDir)
            throws IOException {
        File part = new File(out.getPath() + PART);
        List<String> files;
        boolean done = false;
        try {
            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(part, false))) {
                put(z, TIMELINE, timeline);
                put(z, JOURNAL, journal);
                // Listed after the index was copied: an entry saved meanwhile may add a file
                // without a row, but never a row without its file.
                files = files(filesDir);
                // Photos and audio are compressed already.
                z.setLevel(Deflater.NO_COMPRESSION);
                for (String rel : files) put(z, rel, new File(filesDir, rel));
            }
            if (!part.renameTo(out)) throw new IOException("rename failed: " + out.getName());
            done = true;
        } finally {
            if (!done) part.delete();
        }
        return files;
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
     * Unpacks a backup. The databases go to temp files in the cache. A photo, audio or note
     * file goes to its place in the files directory, but only when it does not exist yet.
     */
    static Extracted read(InputStream data, File cache, File filesDir) throws IOException {
        Extracted x = new Extracted();
        try (ZipInputStream z = new ZipInputStream(data)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String name = e.getName();
                if (TIMELINE.equals(name)) {
                    x.timeline = copy(z, new File(cache, "restore-timeline.db"));
                } else if (JOURNAL.equals(name)) {
                    x.journal = copy(z, new File(cache, "restore-journal.db"));
                } else if (name.matches(FILE_PATTERN)) {
                    File f = new File(filesDir, name);
                    if (!f.exists()) {
                        f.getParentFile().mkdirs();
                        // Renamed when complete, so an interrupted import can be repeated.
                        File part = new File(f.getPath() + PART);
                        boolean done = false;
                        try {
                            copy(z, part);
                            done = part.renameTo(f);
                            if (!done) throw new IOException("rename failed: " + name);
                        } finally {
                            if (!done) part.delete();
                        }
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
}
