package de.ggvalueinc.thru;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Rules for attaching an existing picture or audio file, without Android
 * dependencies. The chosen file is copied into the journal folder; the index
 * only ever learns about a copy that is complete.
 */
public final class JournalImport {

    private JournalImport() { }

    /** Name prefix of the half-finished copies in the cache dir. */
    public static final String STAGE_PREFIX = "import-";

    /** The part of {@link JournalDb} an import needs. */
    public interface Index {
        List<JournalPaths.Media> all();
        void add(JournalPaths.Media m);
    }

    /** File extension to store under, or null if the type is not supported. */
    public static String extension(String kind, String mime, String name) {
        boolean audio = JournalPaths.AUDIO.equals(kind);
        switch (mime == null ? "" : mime.toLowerCase(Locale.US)) {
            case "image/jpeg": if (!audio) return "jpg"; break;
            case "image/png": if (!audio) return "png"; break;
            case "image/webp": if (!audio) return "webp"; break;
            case "image/gif": if (!audio) return "gif"; break;
            case "image/heic": if (!audio) return "heic"; break;
            case "image/heif": if (!audio) return "heif"; break;
            case "audio/mp4":
            case "audio/m4a":
            case "audio/x-m4a": if (audio) return "m4a"; break;
            case "audio/mpeg": if (audio) return "mp3"; break;
            case "audio/ogg":
            case "application/ogg": if (audio) return "ogg"; break;
            case "audio/wav":
            case "audio/x-wav": if (audio) return "wav"; break;
            case "audio/aac": if (audio) return "aac"; break;
            case "audio/flac": if (audio) return "flac"; break;
            case "audio/amr": if (audio) return "amr"; break;
            default: break;
        }
        // Some providers only say application/octet-stream: trust a known suffix.
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot < 0) return null;
        String ext = name.substring(dot + 1).toLowerCase(Locale.US);
        if ("jpeg".equals(ext)) ext = "jpg";
        String known = audio ? " m4a mp3 ogg wav aac flac amr opus " : " jpg png webp gif heic heif ";
        return ext.matches("[a-z0-9]{2,4}") && known.contains(" " + ext + " ") ? ext : null;
    }

    /**
     * EXIF "yyyy:MM:dd HH:mm:ss" as epoch millis, -1 if missing or unusable.
     * Without an offset such as "+02:00" the phone's time zone applies.
     */
    public static long exifTime(String dateTime, String offset) {
        if (dateTime == null) return -1;
        SimpleDateFormat f = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
        f.setLenient(false);
        if (offset != null && offset.matches("[+-]\\d\\d:\\d\\d")) {
            f.setTimeZone(TimeZone.getTimeZone("GMT" + offset));
        }
        String s = dateTime.trim();
        ParsePosition at = new ParsePosition(0);
        java.util.Date d = f.parse(s, at);
        return d != null && at.getIndex() == s.length() && d.getTime() > 0 ? d.getTime() : -1;
    }

    /** Capture time first, then the file date, then now. */
    public static long chooseTime(long exif, long fileDate, long now) {
        if (exif > 0) return exif;
        return fileDate > 0 ? fileDate : now;
    }

    /** Copies the source into a new temporary file; nothing is left behind on failure. */
    public static File stage(InputStream in, File tmpDir) throws IOException {
        File tmp = File.createTempFile(STAGE_PREFIX, ".part", tmpDir);
        boolean done = false;
        try {
            try (OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
            }
            if (tmp.length() == 0) throw new IOException("empty file");
            done = true;
            return tmp;
        } finally {
            if (!done) tmp.delete();
        }
    }

    /**
     * Moves a staged copy to the folder of the tapped row and indexes it. The
     * row alone decides the owner; {@code when} is only stored and shown. An
     * existing file is never replaced, and a failed insert removes the copy.
     */
    public static JournalPaths.Media store(Index index, File filesDir, File staged,
            JournalPaths.Row row, String kind, String ext, long when) throws IOException {
        JournalPaths.Media m = JournalPaths.owner(index.all(), row);
        m.kind = kind;
        m.created = when;
        String folder = JournalPaths.dir(m.ownerType, m.ownerId, kind);
        File dir = new File(filesDir, folder);
        File target = null;
        boolean done = false;
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdirs");
            int n = 1;
            File f = new File(dir, JournalPaths.fileName(when, n, ext));
            // createNewFile reserves the name atomically.
            while (!f.createNewFile()) f = new File(dir, JournalPaths.fileName(when, ++n, ext));
            target = f;
            if (!staged.renameTo(target)) throw new IOException("rename");
            m.path = folder + "/" + target.getName();
            index.add(m);
            done = true;
            return m;
        } finally {
            if (!done) {
                if (target != null) target.delete();
                // Only empty folders go away.
                if (dir.delete()) dir.getParentFile().delete();
            }
        }
    }
}
