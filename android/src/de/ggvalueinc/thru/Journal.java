package de.ggvalueinc.thru;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Photos and voice notes on places and movements, exposed to the page as
 * {@code window.Journal}. Everything stays in the app's private files dir.
 * Logs carry counts and error types only, never paths or positions.
 */
public class Journal {

    static final int RC_PHOTO = 41;
    static final int RC_MIC = 42;
    static final int RC_PICK_PHOTO = 43;
    static final int RC_PICK_AUDIO = 44;

    private final Activity act;
    private final WebView web;
    private final JournalDb db;

    /** True while a journal sheet covers the page (blocks pull-to-sync, takes Back). */
    volatile boolean overlayOpen;

    private MediaRecorder recorder;
    private File recording;
    private JournalPaths.Row recordingRow;
    private long recordingSince;
    private MediaPlayer player;
    private volatile long playing = -1;
    private final Object importLock = new Object();

    Journal(Activity act, WebView web) {
        this.act = act;
        this.web = web;
        this.db = new JournalDb(act.getApplicationContext());
    }

    // ---- Page interface -----------------------------------------------------

    @JavascriptInterface
    public void setOverlay(boolean open) {
        overlayOpen = open;
    }

    /**
     * Media for the rows of one day. {@code rows} is a JSON array of
     * {type,start,end,lat,lon}; the answer holds one list per row, the loose
     * entries of that day and the id that is playing.
     */
    @JavascriptInterface
    public String list(String date, String rows) {
        try {
            JSONArray in = new JSONArray(rows);
            List<JournalPaths.Media> all = db.all();
            List<JournalPaths.Row> parsed = new ArrayList<>();
            JSONArray per = new JSONArray();
            for (int i = 0; i < in.length(); i++) {
                JournalPaths.Row r = row(in.getJSONObject(i));
                parsed.add(r);
                per.put(json(JournalPaths.of(all, r)));
            }
            long[] span = Export.span(date);
            JSONObject o = new JSONObject();
            o.put("rows", per);
            o.put("loose", json(JournalPaths.loose(all, parsed, span[0], span[1])));
            o.put("playing", playing);
            return o.toString();
        } catch (Exception e) {
            Log.w("JOURNAL", "list failed: " + e.getClass().getSimpleName());
            return "{}";
        }
    }

    @JavascriptInterface
    public void takePhoto(String target) {
        act.runOnUiThread(() -> {
            try {
                File[] old = act.getCacheDir()
                        .listFiles((d, n) -> n.startsWith(ShareFiles.CAPTURE_PREFIX));
                if (old != null) for (File f : old) f.delete();
                String name = ShareFiles.CAPTURE_PREFIX + System.currentTimeMillis() + ".jpg";
                // Kept in prefs: Android may kill the app while the camera is open.
                prefs().edit().putString("photoTarget", target).putString("photoFile", name).commit();
                Uri out = ShareFiles.uriFor(name);
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, out);
                i.setClipData(ClipData.newRawUri("photo", out));
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.startActivityForResult(i, RC_PHOTO);
            } catch (Exception e) {
                Log.w("JOURNAL", "camera failed: " + e.getClass().getSimpleName());
                emit("error", "No camera app available.");
            }
        });
    }

    /** Attach pictures that are already on the phone. */
    @JavascriptInterface
    public void pickPhotos(String target) {
        pick(target, RC_PICK_PHOTO);
    }

    /** Attach audio files that are already on the phone. */
    @JavascriptInterface
    public void pickAudio(String target) {
        pick(target, RC_PICK_AUDIO);
    }

    @JavascriptInterface
    public void startAudio(String target) {
        act.runOnUiThread(() -> {
            if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                prefs().edit().putString("audioTarget", target).commit();
                act.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RC_MIC);
                return;
            }
            record(target);
        });
    }

    /** Seconds of the running recording, -1 if none. */
    @JavascriptInterface
    public synchronized long recordingSeconds() {
        return recorder == null ? -1 : (SystemClock.elapsedRealtime() - recordingSince) / 1000;
    }

    @JavascriptInterface
    public void stopAudio(boolean keep) {
        act.runOnUiThread(() -> finishRecording(keep));
    }

    /** Small preview, or the screen-sized picture, as a data URL. */
    @JavascriptInterface
    public String image(String id, boolean full) {
        JournalPaths.Media m = find(id);
        if (m == null) return "";
        try {
            File f = file(m);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int want = full ? 1600 : 160;
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= want) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return "";
            int turn = new ExifInterface(f.getPath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int deg = turn == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                    : turn == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : turn == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            if (deg != 0) {
                Matrix mx = new Matrix();
                mx.postRotate(deg);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), mx, true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, full ? 88 : 75, out);
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            Log.w("JOURNAL", "preview failed: " + e.getClass().getSimpleName());
            return "";
        }
    }

    /** Plays a voice note; the same id again stops it. */
    @JavascriptInterface
    public void play(String id) {
        act.runOnUiThread(() -> {
            JournalPaths.Media m = find(id);
            boolean same = m != null && m.id == playing;
            stopPlaying();
            if (m != null && !same) {
                try {
                    player = new MediaPlayer();
                    player.setDataSource(file(m).getPath());
                    player.setOnCompletionListener(p -> { stopPlaying(); emit("changed", ""); });
                    player.prepare();
                    player.start();
                    playing = m.id;
                } catch (Exception e) {
                    stopPlaying();
                    Log.w("JOURNAL", "play failed: " + e.getClass().getSimpleName());
                    emit("error", "Could not play this recording.");
                }
            }
            emit("changed", "");
        });
    }

    /** A written note for the same place or movement as the picked entry. Text only, no file. */
    @JavascriptInterface
    public void addNote(String target, String text) {
        act.runOnUiThread(() -> {
            try {
                String clean = text == null ? "" : text.trim();
                if (clean.isEmpty()) { emit("error", "The note is empty."); return; }
                JournalPaths.Row r = row(new JSONObject(target));
                long now = System.currentTimeMillis();
                // The note is also a plain text file, so it can be read or backed up on its own.
                File f = newFile(r, JournalPaths.NOTE, now);
                try (java.io.OutputStreamWriter w = new java.io.OutputStreamWriter(
                        new java.io.FileOutputStream(f), java.nio.charset.StandardCharsets.UTF_8)) {
                    w.write(clean);
                }
                JournalPaths.Media m = JournalPaths.owner(db.all(), r);
                m.kind = JournalPaths.NOTE;
                m.text = clean;
                m.created = now;
                m.path = f.getPath().substring(act.getFilesDir().getPath().length() + 1);
                db.add(m);
                Log.w("JOURNAL", "saved note · " + db.all().size() + " total");
                emit("saved", "Note added");   // the page repaints on this
            } catch (Exception e) {
                Log.w("JOURNAL", "note failed: " + e.getClass().getSimpleName());
                // Test variant only: the release keeps the plain message.
                emit("error", DebugFlag.WEB
                        ? "The note could not be saved: " + e
                        : "The note could not be saved.");
            }
        });
    }

    // Zustand des laufenden Players fuer die Steuerung in der Kalenderansicht.
    @JavascriptInterface
    public String status() {
        try {
            MediaPlayer p = player;
            boolean on = p != null && playing >= 0;
            JSONObject o = new JSONObject();
            o.put("playing", playing);
            o.put("on", on);
            o.put("pos", on ? p.getCurrentPosition() : 0);
            o.put("dur", on ? p.getDuration() : 0);
            o.put("isPlaying", on && p.isPlaying());
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    // Spulen: Position in Millisekunden.
    @JavascriptInterface
    public void seek(long ms) {
        act.runOnUiThread(() -> {
            if (player != null) {
                try { player.seekTo((int) Math.max(0, ms)); } catch (Exception e) { Log.w("JOURNAL", "seek failed"); }
            }
            emit("changed", "");
        });
    }

    // Abspielgeschwindigkeit, z. B. 1.0 oder 2.0.
    @JavascriptInterface
    public void speed(double x) {
        act.runOnUiThread(() -> {
            if (player != null) {
                try {
                    player.setPlaybackParams(player.getPlaybackParams().setSpeed((float) x));
                } catch (Exception e) { Log.w("JOURNAL", "speed failed"); }
            }
            emit("changed", "");
        });
    }

    @JavascriptInterface
    public void remove(String id) {
        act.runOnUiThread(() -> {
            JournalPaths.Media m = find(id);
            if (m == null) return;
            if (m.id == playing) stopPlaying();
            // Notes have no file; photos and audio do.
            File f = m.path == null ? null : file(m);
            if (f != null && f.exists() && !f.delete()) {
                emit("error", "Could not delete the file.");
                return;
            }
            db.delete(m.id);
            // Drop empty folders: images or audio, then the owner folder.
            File dir = f == null ? null : f.getParentFile();
            if (dir != null && dir.delete()) dir.getParentFile().delete();
            Log.w("JOURNAL", "deleted · " + db.all().size() + " left");
            emit("changed", "");
        });
    }

    // ---- Activity callbacks -------------------------------------------------

    void onPhotoResult(int result) {
        String target = prefs().getString("photoTarget", null);
        String name = prefs().getString("photoFile", null);
        prefs().edit().remove("photoTarget").remove("photoFile").apply();
        if (target == null || name == null) return;
        File shot = new File(act.getCacheDir(), name);
        if (result != Activity.RESULT_OK || shot.length() == 0) {
            shot.delete();
            return;
        }
        new Thread(() -> {
            try {
                long now = System.currentTimeMillis();
                JournalPaths.Row r = row(new JSONObject(target));
                File f = newFile(r, JournalPaths.IMAGE, now);
                try (InputStream in = new FileInputStream(shot);
                     OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                store(r, JournalPaths.IMAGE, f, now);
                shot.delete();
                emit("saved", "Photo added");
            } catch (Exception e) {
                Log.w("JOURNAL", "photo not saved: " + e.getClass().getSimpleName());
                emit("error", "Could not save the photo.");
            }
        }, "journal-photo").start();
    }

    void onImportResult(int request, int result, Intent data) {
        String target = prefs().getString("importTarget", null);
        prefs().edit().remove("importTarget").apply();
        if (target == null || result != Activity.RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        String kind = request == RC_PICK_PHOTO ? JournalPaths.IMAGE : JournalPaths.AUDIO;
        emit("busy", "Importing\u2026");
        new Thread(() -> importAll(target, kind, uris), "journal-import").start();
    }

    void onMicPermission(boolean granted) {
        String target = prefs().getString("audioTarget", null);
        prefs().edit().remove("audioTarget").apply();
        if (target == null) return;
        if (granted) record(target);
        else emit("error", "Microphone access is needed for voice notes.");
    }

    /** Leaving the app: Android mutes a background microphone, so keep what we have. */
    void onStop() {
        finishRecording(true);
        if (player != null) {
            stopPlaying();
            emit("changed", "");
        }
    }

    // ---- Internals ----------------------------------------------------------

    private SharedPreferences prefs() {
        return act.getSharedPreferences("journal", Context.MODE_PRIVATE);
    }

    private void pick(String target, int request) {
        act.runOnUiThread(() -> {
            try {
                // Kept in prefs: Android may kill the app while the picker is open.
                prefs().edit().putString("importTarget", target).commit();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                if (request == RC_PICK_PHOTO) {
                    i.setType("image/*");
                } else {
                    // Some providers file .ogg under application/ogg.
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "application/ogg"});
                }
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                act.startActivityForResult(i, request);
            } catch (Exception e) {
                Log.w("JOURNAL", "picker failed: " + e.getClass().getSimpleName());
                emit("error", "No file picker available.");
            }
        });
    }

    private void importAll(String target, String kind, List<Uri> uris) {
        synchronized (importLock) {
            // Left over from a run that Android killed halfway.
            File[] old = act.getCacheDir()
                    .listFiles((d, n) -> n.startsWith(JournalImport.STAGE_PREFIX));
            if (old != null) for (File f : old) f.delete();
            int added = 0;
            String problem = "";
            for (Uri uri : uris) {
                try {
                    String why = importOne(row(new JSONObject(target)), kind, uri);
                    if (why == null) added++;
                    else problem = why;
                } catch (Exception e) {
                    Log.w("JOURNAL", "import failed: " + e.getClass().getSimpleName());
                    String text = e.getClass().getSimpleName() + " " + e.getMessage();
                    problem = text.contains("ENOSPC") || text.contains("SQLiteFull")
                            ? "Not enough storage." : "Could not import the file.";
                }
            }
            boolean image = JournalPaths.IMAGE.equals(kind);
            if (added == uris.size()) {
                emit("saved", added == 1 ? (image ? "Photo added" : "Audio file added")
                        : added + (image ? " photos added" : " audio files added"));
            } else if (added > 0) {
                emit("saved", added + " of " + uris.size() + " added. " + problem);
            } else {
                emit("error", problem);
            }
        }
    }

    /** Copies one picked file. Returns null on success, else the message to show. */
    private String importOne(JournalPaths.Row r, String kind, Uri uri) throws Exception {
        String name = null;
        long fileDate = 0;
        try (Cursor c = act.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (col >= 0) name = c.getString(col);
                col = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                if (col >= 0) fileDate = c.getLong(col);
                col = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
                if (fileDate <= 0 && col >= 0) fileDate = c.getLong(col) * 1000;
            }
        } catch (Exception e) {
            Log.w("JOURNAL", "no file details: " + e.getClass().getSimpleName());
        }
        String ext = JournalImport.extension(kind, act.getContentResolver().getType(uri), name);
        if (ext == null) return "Unsupported file type.";
        File staged = null;
        try {
            try (InputStream in = act.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("no stream");
                staged = JournalImport.stage(in, act.getCacheDir());
            }
            long taken = -1;
            if (JournalPaths.IMAGE.equals(kind)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(staged.getPath(), o);
                if (o.outWidth <= 0) return "Could not read this picture.";
                try {
                    ExifInterface exif = new ExifInterface(staged.getPath());
                    taken = JournalImport.exifTime(
                            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                            exif.getAttribute("OffsetTimeOriginal"));
                } catch (java.io.IOException e) {
                    Log.w("JOURNAL", "no EXIF: " + e.getClass().getSimpleName());
                }
            }
            long when = JournalImport.chooseTime(taken, fileDate, System.currentTimeMillis());
            synchronized (this) {
                JournalImport.store(db, act.getFilesDir(), staged, r, kind, ext, when);
            }
            Log.w("JOURNAL", "imported " + kind + " \u00b7 " + db.all().size() + " total");
            return null;
        } finally {
            if (staged != null) staged.delete();   // already moved on success
        }
    }

    private synchronized void record(String target) {
        if (recorder != null) return;
        try {
            stopPlaying();
            recordingRow = row(new JSONObject(target));
            recording = new File(act.getCacheDir(), "recording.m4a");
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setOutputFile(recording.getPath());
            recorder.prepare();
            recorder.start();
            recordingSince = SystemClock.elapsedRealtime();
            act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            emit("recording", "");
        } catch (Exception e) {
            if (recorder != null) recorder.release();
            recorder = null;
            Log.w("JOURNAL", "recording failed: " + e.getClass().getSimpleName());
            emit("error", "Could not start the microphone.");
        }
    }

    private synchronized void finishRecording(boolean keep) {
        if (recorder == null) return;
        boolean ok = true;
        try {
            recorder.stop();
        } catch (RuntimeException e) {
            ok = false;          // stopped before the first audio frame
        }
        recorder.release();
        recorder = null;
        act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String message = "";
        if (keep && ok) {
            try {
                long now = System.currentTimeMillis();
                File f = newFile(recordingRow, JournalPaths.AUDIO, now);
                if (!recording.renameTo(f)) throw new java.io.IOException("rename");
                store(recordingRow, JournalPaths.AUDIO, f, now);
                message = "Voice note added";
            } catch (Exception e) {
                Log.w("JOURNAL", "voice note not saved: " + e.getClass().getSimpleName());
                message = "Could not save the voice note.";
            }
        } else if (keep) {
            message = "Recording was too short.";
        }
        recording.delete();
        emit("stopped", message);
    }

    /** A free file name in the folder of the row's owner. */
    private synchronized File newFile(JournalPaths.Row r, String kind, long now) throws Exception {
        JournalPaths.Media o = JournalPaths.owner(db.all(), r);
        File dir = new File(act.getFilesDir(), JournalPaths.dir(o.ownerType, o.ownerId, kind));
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("mkdirs");
        int n = 1;
        File f = new File(dir, JournalPaths.fileName(kind, now, n));
        while (f.exists()) f = new File(dir, JournalPaths.fileName(kind, now, ++n));
        return f;
    }

    private synchronized void store(JournalPaths.Row r, String kind, File f, long now) {
        JournalPaths.Media m = JournalPaths.owner(db.all(), r);
        m.kind = kind;
        m.created = now;
        String base = act.getFilesDir().getPath() + "/";
        m.path = f.getPath().substring(base.length());
        db.add(m);
        Log.w("JOURNAL", "saved " + kind + " · " + db.all().size() + " total");
    }

    private File file(JournalPaths.Media m) {
        return new File(act.getFilesDir(), m.path);
    }

    private JournalPaths.Media find(String id) {
        for (JournalPaths.Media m : db.all()) {
            if (String.valueOf(m.id).equals(id)) return m;
        }
        return null;
    }

    private static JournalPaths.Row row(JSONObject o) throws Exception {
        JournalPaths.Row r = new JournalPaths.Row();
        r.type = o.getString("type");
        r.start = o.getLong("start");
        r.end = o.getLong("end");
        r.lat = o.optDouble("lat", 0);
        r.lon = o.optDouble("lon", 0);
        return r;
    }

    // Laenge einer Aufnahme in Millisekunden (0, wenn sie sich nicht lesen laesst).
    private long durationMs(JournalPaths.Media m) {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(file(m).getPath());
            String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    private JSONArray json(List<JournalPaths.Media> list) throws Exception {
        JSONArray a = new JSONArray();
        for (JournalPaths.Media m : list) {
            JSONObject o = new JSONObject().put("id", m.id).put("kind", m.kind).put("created", m.created);
            if (m.text != null) o.put("text", m.text);
            if ("audio".equals(m.kind)) o.put("dur", durationMs(m));
            a.put(o);
        }
        return a;
    }

    private void stopPlaying() {
        if (player != null) {
            player.release();
            player = null;
        }
        playing = -1;
    }

    private void emit(String event, String message) {
        web.post(() -> web.evaluateJavascript("window.__journal&&window.__journal("
                + JSONObject.quote(event) + "," + JSONObject.quote(message) + ")", null));
    }
}
