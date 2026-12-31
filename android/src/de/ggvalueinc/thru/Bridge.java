package de.ggvalueinc.thru;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.PowerManager;
import android.webkit.JavascriptInterface;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Brücke zwischen der HTML-Oberfläche und den Android-Daten. */
public class Bridge {

    private final Context ctx;
    private final Db db;

    // ---- Ortsverzeichnis und Schritte --------------------------------------

    /** Zuletzt gelesene Schritte des Systems, für den gezeigten Tag. */
    private static List<Health.Chunk> steps = null;
    private static long stepsFrom = 0, stepsAt = 0;
    private static boolean stepsLoading = false;
    private static String stepsError = null;
    /** Aggregierte (deduplizierte) Gesamtschritte des Tages, korrekt laut Health Connect. */
    /**
     * Tagessummen je Tagesbeginn. Frueher lag die Summe in einer einzigen Variablen —
     * beim Blaettern durch die Tage ueberschrieben sich die Antworten, und ein Tag zeigte
     * die Schritte eines anderen (Log 22.12. 00:51: 8230, 8975, 6015 innerhalb von 32
     * Sekunden, danach "steps 16460" fuer den 19.12.).
     */
    private static final java.util.Map<Long, Long> AGG_BY_DAY = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Long, Long> AGG_SEEN_AT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Long> AGG_LOADING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static long stepsAgg = -1;
    /** Fortschritt des Health-Abgleichs: geschrieben / gesamt, -1 wenn keiner laeuft. */
    private static volatile int syncDone = -1, syncTotal = 0;
    /** Ergebnis des letzten Abgleichs; null solange keines vorliegt. */
    private static volatile String syncMessage = null;
    /** Schaltet die Zug-Aktualisierung frei: Meldet die Oberfläche, ob alle inneren
     *  Blätter (Einstellungen, Einrichtung) am oberen Rand stehen. Nur dann darf
     *  Java den Zug von oben für sich entwenden (Pull-Aktualisierung, Flo 24.12.). */
    public volatile boolean listTop = true;
    /** The native map below the page; set by the activity. */
    volatile MapPort map;

    /**
     * Where the page leaves room for the map, as fractions of the viewport. blockers holds
     * more rectangles ("l,t,r,b;…") inside it that belong to the page, such as buttons.
     */
    @JavascriptInterface
    public void setMapRect(float left, float top, float right, float bottom,
                           boolean touchable, String blockers) {
        MapPort m = map;
        if (m == null) return;
        String[] parts = blockers == null || blockers.isEmpty() ? new String[0] : blockers.split(";");
        float[][] blocked = new float[parts.length][4];
        for (int i = 0; i < parts.length; i++) {
            String[] v = parts[i].split(",");
            for (int j = 0; j < 4 && j < v.length; j++) blocked[i][j] = Float.parseFloat(v[j]);
        }
        m.place(new float[]{left, top, right, bottom}, touchable, blocked);
    }

    /** Track, road packages and home of the shown day. */
    @JavascriptInterface
    public void mapData(String json) {
        MapPort m = map;
        if (m != null) m.data(json);
    }

    /** Starts of legs whose mode doubt is already in the log; cleared on each app start. */
    private static final java.util.Set<Long> LOGGED_UNSURE = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    @JavascriptInterface
    public void mapZoom(double factor) {
        MapPort m = map;
        if (m != null && factor > 0) m.zoomBy(factor);
    }

    @JavascriptInterface
    public void mapCenter(double lat, double lon) {
        MapPort m = map;
        if (m != null) m.center(lat, lon);
    }
    /** Zeitpunkt des zuletzt übernommenen Aggregatswerts (Ausreißer-Schutz). */
    private static long stepsAggSeenAt = 0;
    private static boolean stepsAggLoading = false;
    private static String stepsAggError = null;

    public Bridge(Context ctx, Db db) {
        this.ctx = ctx;
        this.db = db;
        // Die fruehere Provider-Uebernahme entfaellt: die alte App verlangt fuer ihre
        // Rohpunkte eine Berechtigung, die keine fremde App erhalten kann (Review F03).
        // Der Import laeuft jetzt ueber ImportActivity und den Teilen-Dialog.
    }

    /**
     * Ankerpunkt für die Paket-Vorschläge: der erste je gespeicherte Ort.
     * Solange es keinen gibt, der neueste; ohne Punkte bleibt der Anker leer.
     * Liefert {"lat":…,"lon":…,"ts":…} oder {}.
     */
    @JavascriptInterface
    public String home() {
        Seg.P p = db.first();
        if (p == null) p = db.last();
        if (p == null || (p.lat == 0 && p.lon == 0)) return "{}";
        return "{\"lat\":\"" + round5(p.lat) + "\",\"lon\":\"" + round5(p.lon) +
                "\",\"ts\":" + p.ts + "}";
    }

    // ---- Einrichtung beim ersten Start -------------------------------------

    private void ui(Runnable r) {
        if (ctx instanceof Activity) ((Activity) ctx).runOnUiThread(r);
        else r.run();
    }

    /** Was schon erlaubt ist und ob die Einrichtung abgeschlossen wurde. */
    @JavascriptInterface
    public String setupState() {
        return Setup.state(ctx);
    }

    // ---- Feedback & Web (Flo 24.12.: feedback to the crew, support via Ko-fi) --

    /** Opens a web link in the system browser (support page, Ko-fi). */
    @JavascriptInterface
    public void openUrl(String url) {
        ui(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse(String.valueOf(url)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Exception e) {
                Log.w("BRIDGE", "openUrl failed: " + e);
            }
        });
    }

    /**
     * Sends one feedback note to the team through valueinc.de over HTTPS.
     * Returns "sent", "queued" (stored locally, retried on the next send or app
     * start) or "too-long". No identity travels with the note — only the note
     * kind (bug/feature/other), the app version and the time.
     */
    @JavascriptInterface
    public String sendFeedback(String text, String cat) {
        String t = String.valueOf(text == null ? "" : text).trim();
        if (t.isEmpty()) return "";
        if (t.length() > 2000) return "too-long";
        java.util.List<String> items = drainQueue();
        items.add(payload(t, cat));
        java.util.List<String> back = new java.util.ArrayList<>();
        int sent = 0;
        for (String body : items) {
            if (postFeedback(body)) sent++;
            else back.add(body);
        }
        saveQueue(back);
        Log.w("BRIDGE", "feedback: " + sent + " sent, " + back.size() + " queued");
        return back.isEmpty() ? "sent" : "queued";
    }

    /** One JSON line per note: {"t": text, "cat": bug|feature|other, "v": versionName, "ts": ms epoch} */
    private String payload(String text, String cat) {
        String esc = text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "").replace("\n", "\\n").replace("\t", "\\t");
        String ver = "?";
        try {
            ver = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
        }
        String kind = "other";
        if (cat != null) {
            String c = cat.trim().toLowerCase(Locale.US);
            if (c.equals("bug") || c.equals("feature") || c.equals("other")) kind = c;
        }
        return "{\"t\":\"" + esc + "\",\"cat\":\"" + kind + "\",\"v\":\"" + ver + "\",\"ts\":"
                + System.currentTimeMillis() + "}";
    }

    /** POST to https://valueinc.de/feedback; 204 counts as delivered. */
    private static boolean postFeedback(String body) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL("https://valueinc.de/feedback").openConnection();
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setDoOutput(true);
            java.io.OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();
            int code = c.getResponseCode();
            try { c.getInputStream().close(); } catch (Exception e) { }
            return code >= 200 && code < 300;
        } catch (Throwable t) {
            Log.w("BRIDGE", "feedback post failed: " + t);
            return false;
        }
    }

    /** Unsent notes from the app files dir; the queue is deleted while reading. */
    private java.util.List<String> drainQueue() {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.io.File f = new java.io.File(ctx.getFilesDir(), "feedback_queue.txt");
        try {
            if (f.exists()) {
                java.util.List<String> lines =
                        java.nio.file.Files.readAllLines(f.toPath());
                for (String l : lines) if (!l.trim().isEmpty()) out.add(l.trim());
                f.delete();
            }
        } catch (Exception e) {
            Log.w("BRIDGE", "feedback queue read failed: " + e);
        }
        return out;
    }

    /** Back to disk: every note that could not be delivered just now. */
    private void saveQueue(java.util.List<String> lines) {
        java.io.File f = new java.io.File(ctx.getFilesDir(), "feedback_queue.txt");
        try {
            if (lines.isEmpty()) return;
            java.nio.file.Files.write(f.toPath(), lines);
        } catch (Exception e) {
            Log.w("BRIDGE", "feedback queue write failed: " + e);
        }
    }

    /** Fragt Meldungen, Standort und Bewegungsmelder ab. */
    @JavascriptInterface
    public void askCore() {
        if (ctx instanceof Activity) ui(() -> Setup.askCore((Activity) ctx));
    }

    /** Öffnet die App-Einstellungen, wo „Immer zulassen" gesetzt wird. */
    @JavascriptInterface
    public void openBackground() {
        if (ctx instanceof Activity) ui(() -> Setup.openBackground((Activity) ctx));
    }

    /** Öffnet die Autostart-Seite des Herstellers, sonst die App-Einstellungen. */
    @JavascriptInterface
    public void openAutostart() {
        if (ctx instanceof Activity) ui(() -> Setup.openAutostart((Activity) ctx));
    }

    @JavascriptInterface
    public void setupDone() {
        Setup.setDone(ctx, true);
        Log.w("SETUP", "finished");
    }

    /** Nur zum Nachsehen: Einrichtung wieder auf Anfang. */
    @JavascriptInterface
    public void setupReset() {
        Setup.setDone(ctx, false);
        Log.w("SETUP", "reset");
    }

    /** Meldung aus der Oberfläche ins Protokoll schreiben. */
    @JavascriptInterface
    public void note(String msg) {
        Log.w("JS", msg == null ? "(empty)" : msg);
    }

    @JavascriptInterface
    public String today() {
        Calendar c = Calendar.getInstance();
        return dayJson(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
    }

    @JavascriptInterface
    public String day(String date) {
        try {
            String[] p = date.split("-");
            return dayJson(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]));
        } catch (Exception e) {
            return today();
        }
    }

    @JavascriptInterface
    public String days() {
        StringBuilder sb = new StringBuilder("[");
        List<String> ds = db.days();
        for (int i = 0; i < ds.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(ds.get(i)).append('"');
        }
        return sb.append(']').toString();
    }

    @JavascriptInterface
    public boolean running() {
        return TrackService.isRunning();
    }

    @JavascriptInterface
    public String start() {
        // Immer wirklich starten: der Dienst selbst entscheidet, ob er schon läuft.
        // Ein früher Ausstieg hier würde bei einem veralteten Zustand den Knopf tot wirken lassen.
        try {
            Intent i = new Intent(ctx, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
            Log.w("APP", "start requested");
            return "ok";
        } catch (Throwable t) {
            Log.w("APP", "start failed: " + t);
            return "failed: " + t.getClass().getSimpleName();
        }
    }

    @JavascriptInterface
    public String stop() {
        try {
            ctx.stopService(new Intent(ctx, TrackService.class));
            Log.w("APP", "stop requested");
            return "ok";
        } catch (Throwable t) {
            Log.w("APP", "stop failed: " + t);
            return "failed";
        }
    }

    /** Ist der Standort auch im Hintergrund erlaubt? */
    @JavascriptInterface
    public boolean bgGranted() {
        if (Build.VERSION.SDK_INT < 29) return true;
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Fordert "Immer erlauben" an. Ab Android 11 zeigt das System keinen Dialog mehr,
     * sondern schickt den Nutzer in die App-Einstellungen.
     */
    @JavascriptInterface
    public String requestBackground() {
        if (!(ctx instanceof Activity)) return "noactivity";
        final Activity act = (Activity) ctx;
        act.runOnUiThread(new Runnable() {
            public void run() {
                if (bgGranted()) { openAppSettings(act); return; }
                if (Build.VERSION.SDK_INT >= 29) {
                    act.requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 9);
                }
            }
        });
        return "ok";
    }

    @JavascriptInterface
    public String openSettings() {
        if (!(ctx instanceof Activity)) return "noactivity";
        final Activity act = (Activity) ctx;
        act.runOnUiThread(new Runnable() {
            public void run() { openAppSettings(act); }
        });
        return "ok";
    }

    private static void openAppSettings(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + act.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception ignored) { }
    }

    @JavascriptInterface
    public void clear() {
        db.clear();
        invalidateDayCache();
    }

    @JavascriptInterface
    public int pointCount() {
        return db.count();
    }

    // ---- Handkorrekturen ----------------------------------------------------

    /**
     * Setzt die Fortbewegungsart eines Abschnitts von Hand. mode "auto" nimmt die
     * Korrektur zurück. Jede Änderung landet im Protokoll und dient als Rückmeldung,
     * wie gut die automatische Erkennung lag.
     */
    @JavascriptInterface
    public String setMode(String startStr, String endStr, String mode) {
        try {
            long start = Long.parseLong(startStr);
            long end = Long.parseLong(endStr);
            Log.w("MODE", "request " + start + "-" + end + " -> " + mode);
            if (end <= start) return "badrange";
            if ("auto".equals(mode)) {
                db.clearFix(start, end);
                invalidateDayCache();
                Log.w("MODE", "range " + start + "-" + end + " back to automatic");
                return "ok";
            }
            if (!isMode(mode)) return "badmode";
            String auto = autoModeFor(start, end);
            db.clearFix(start, end);
            long day = dayStartOf(start);
            List<Seg.P> pts = db.range(day, Days.next(day));
            end = Seg.fixEnd(start, end, pts.isEmpty() ? 0 : pts.get(pts.size() - 1).ts);
            db.putFix(start, end, mode, auto);
            invalidateDayCache();
            Log.w("MODE", "range " + start + "-" + end + " set to " + mode
                    + " (automatic said " + auto + ")");
            return "ok";
        } catch (Exception e) {
            Log.w("MODE", "failed: " + e);
            return "error: " + e;
        }
    }

    private static boolean isMode(String m) {
        return Seg.STILL.equals(m) || Seg.WALK.equals(m) || Seg.RUN.equals(m)
                || Seg.CYCLE.equals(m) || Seg.DRIVE.equals(m) || Seg.TRANSIT.equals(m)
                || Seg.UNKNOWN.equals(m);
    }

    /** Welche Art hatte die Automatik für diesen Zeitraum? Für die Rückmeldung. */
    /**
     * Was die Automatik fuer diesen Zeitraum erkannt hat — als Text, fuer die Diagnose.
     * Damit laesst sich am Geraet nachsehen, ob eine angezeigte Art von der Automatik
     * abweicht oder ob nur die Anzeige hinterherhaengt.
     */
    @JavascriptInterface
    public String autoMode(String startStr, String endStr) {
        try {
            return autoModeFor(Long.parseLong(startStr), Long.parseLong(endStr));
        } catch (Exception e) {
            return "error: " + e;
        }
    }

    private String autoModeFor(long start, long end) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(start);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        long dayStart = c.getTimeInMillis();
        List<Seg.S> segs = Seg.build(db.range(dayStart, Days.next(dayStart)));
        // Frueher zaehlte schon ein Segment, das den Bereich nur an einer Grenze beruehrt
        // (s.start <= end && s.end >= start). Fuer eine Luecke, die direkt hinter einem
        // Drive-Weg liegt, kam dadurch "drive" heraus, waehrend die Anzeige "Unclear"
        // zeigte — im Protokoll als "set to drive (automatic said drive)" sichtbar.
        // Jetzt zaehlt nur echte Ueberdeckung, gewichtet nach Strecke wie in Places.dominant.
        String best = Seg.UNKNOWN;
        double bestDist = -1;
        for (Seg.S s : segs) {
            long lo = Math.max(start, s.start);
            long hi = Math.min(end, s.end);
            long overlap = hi - lo;
            if (overlap <= 0) continue;
            double d = Places.weight(s) * ((double) overlap / Math.max(1, s.end - s.start));
            if (d > bestDist) {
                bestDist = d;
                best = s.mode == null ? Seg.UNKNOWN : s.mode;
            }
        }
        return best;
    }

    // ---- Protokoll und Diagnose --------------------------------------------

    /** Strecke der zuletzt berechneten Tagesauswertung, die über Lücken überbrückt wurde. */
    private static long bridgedMeters = 0;

    private boolean batteryUnrestricted() {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** Ein Klick, damit Android die Aufzeichnung nicht im Schlaf abschaltet. */
    @JavascriptInterface
    public String requestUnrestricted() {
        if (!(ctx instanceof Activity)) return "noactivity";
        final Activity act = (Activity) ctx;
        act.runOnUiThread(new Runnable() {
            public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= 23) {
                        Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + act.getPackageName()));
                        act.startActivity(i);
                        Log.w("BATT", "asked for unrestricted battery");
                    }
                } catch (Exception e) {
                    Log.w("BATT", "request failed: " + e);
                    openAppSettings(act);
                }
            }
        });
        return "ok";
    }

    /** Zustand in einem Satz je Zeile, für die Diagnose-Karte im UI. */
    @JavascriptInterface
    public String diag() {
        boolean fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        boolean gps = false, net = false;
        try { gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception ignored) { }
        try { net = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Exception ignored) { }

        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        int today = db.count(c.getTimeInMillis(), Days.next(c.getTimeInMillis()));

        long age = TrackService.lastFixMs == 0 ? -1
                : (System.currentTimeMillis() - TrackService.lastFixMs) / 1000;

        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        sb.append("\"recording\":").append(TrackService.isRunning()).append(',');
        sb.append("\"fine\":").append(fine).append(',');
        sb.append("\"coarse\":").append(coarse).append(',');
        sb.append("\"bg\":").append(bgGranted()).append(',');
        sb.append("\"gps\":").append(gps).append(',');
        sb.append("\"net\":").append(net).append(',');
        sb.append("\"pointsToday\":").append(today).append(',');
        sb.append("\"fixes\":").append(TrackService.fixes).append(',');
        sb.append("\"drops\":").append(TrackService.drops).append(',');
        sb.append("\"gaps\":").append(TrackService.gaps).append(',');
        sb.append("\"fixAge\":").append(age).append(',');
        sb.append("\"battery\":").append(batteryUnrestricted()).append(',');
        sb.append("\"bridged\":").append(bridgedMeters).append(',');
        sb.append("\"corrections\":").append(db.fixCount()).append(',');
        sb.append("\"logBytes\":").append(Log.size());
        return sb.append('}').toString();
    }

    /** Die letzten Zeilen des Protokolls. */
    @JavascriptInterface
    public String logTail(int bytes) {
        return Log.tail(bytes <= 0 ? 200000 : bytes);
    }

    @JavascriptInterface
    public void clearLog() {
        Log.clear();
    }

    /**
     * Liefert das gefilterte Protokoll als Text, ohne Teilen-Dialog.
     * Fuer die Pruefung am Geraet: so laesst sich nachsehen, welche Zeilen eine
     * Auswahl tatsaechlich enthaelt.
     */
    @JavascriptInterface
    public String logRange(String range) {
        return Log.since(ageOf(range));
    }

    /** Uebersetzt die Auswahl aus dem Dropdown in ein Zeitfenster. */
    private static long ageOf(String range) {
        if (range == null) return 0;
        switch (range) {
            case "1h":  return 60L * 60 * 1000;
            case "6h":  return 6L * 60 * 60 * 1000;
            case "24h": return 24L * 60 * 60 * 1000;
            case "7d":  return 7L * 24 * 60 * 60 * 1000;
            default:    return 0;      // "all"
        }
    }

    /** Öffnet das Teilen-Menü mit dem Protokoll als Textdatei (seit 14.12.). */
    @JavascriptInterface
    public void shareLog(String range) {
        if (!(ctx instanceof Activity)) return;
        final Activity act = (Activity) ctx;
        final long age = ageOf(range);
        final String body = Log.since(age);
        final String text = "thru. log " + Log.stamp() + " · Zeitraum: " + Log.span(age)
                + " · Datei: " + Log.size() + " Bytes\n\n" + body;
        // Der Name traegt Datum, Uhrzeit und Zeitraum: sonst heisst jede Datei gleich
        // und beim Teilen landet immer die aelteste beim Empfaenger.
        final String name = "thru-log-" + Log.stamp().replace(' ', '_').replace(':', '-')
                + "-" + range + ".txt";
        // Als Datei teilen, nicht als Textblock: sonst landet der Log als Chatblase
        // in Telegram und flutet das Kontextfenster des Auswertenden.
        boolean fileOk = false;
        try {
            java.io.File f = new java.io.File(ctx.getCacheDir(), name);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            out.write(text.getBytes("UTF-8"));
            out.close();
            fileOk = true;
        } catch (Exception e) {
            Log.w("LOG", "log file write failed: " + e);
        }
        final boolean asFile = fileOk;
        act.runOnUiThread(new Runnable() {
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT, name);
                    if (asFile) {
                        i.putExtra(Intent.EXTRA_STREAM, ShareFiles.uriFor(name));
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } else {
                        i.putExtra(Intent.EXTRA_TEXT, text);
                    }
                    Intent c = Intent.createChooser(i, "Send log");
                    c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(c);
                    Log.w("LOG", "share sheet opened (" + (asFile ? "file " + name : "text") + ")");
                } catch (Exception e) {
                    Log.w("LOG", "share failed: " + e);
                }
            }
        });
    }

    // ---- Schritte aus Health Connect ---------------------------------------

    /** Zustand der Schrittzählung: ok, denied, unavailable oder error. */
    /** Oeffnet den Import der Tagesexporte aus der alten App (14.12.). */
    @JavascriptInterface
    public void importFiles() {
        try {
            Intent i = new Intent(ctx, ImportActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            Log.w("IMPORT", "Start fehlgeschlagen: " + e);
        }
    }

    @JavascriptInterface
    public String stepsState() {
        String s = Health.state(ctx);
        if ("ok".equals(s) && steps == null && stepsError != null) return "error";
        return s;
    }


    /**
     * Zieht die Tageswerte aus Health Connect nach — fuer alle Tage, an denen die App
     * Messpunkte hat. Wird vom Knopf in den Einstellungen gerufen (Flo, 23.12.: "Daten
     * nachgezogen hast du jetzt aber nicht" — der Abgleich lief nur beim Start und ohne
     * jede Rueckmeldung).
     */
    @android.webkit.JavascriptInterface
    public String syncHealthDays() {
        syncMessage = null;
        if (!Health.granted(ctx)) {
            Health.request((Activity) ctx);
            syncMessage = "Health Connect access is missing — allow it, then pull again.";
            return syncMessage;
        }
        Db d = new Db(ctx.getApplicationContext());
        java.util.List<Long> days = d.daysWithPoints();
        d.close();
        if (days.isEmpty()) return "No days with data yet.";
        final long first = days.get(0);
        final long last = days.get(days.size() - 1);
        new Thread(() -> {
            HealthDays.sync(ctx, first, Days.next(Days.next(last)),
                    (doneSoFar, totalDays) -> { syncDone = doneSoFar; syncTotal = totalDays; },
                    (n, err) -> {
                        invalidateDayCache();
                        syncDone = -1;
                        syncMessage = err == null
                                ? "Import finished — " + n + " day(s) updated."
                                : "Import stopped: " + err;
                        Log.w("HC", "manual sync: " + n + " day(s)"
                                + (err == null ? "" : " (" + err + ")"));
                    });
        }, "health-manual-sync").start();
        int count = days.size();
        return "Pulling " + count + " day(s) from Health Connect — this takes a moment.";
    }

    /** Stand des Abgleichs als JSON: {"done":n,"total":m} oder {"done":-1}. */
    @android.webkit.JavascriptInterface
    public String syncProgress() {
        String msg = syncMessage == null ? "" : syncMessage.replace("\"", "'");
        if (syncDone < 0) {
            return "{\"done\":-1,\"message\":\"" + msg + "\"}";
        }
        return "{\"done\":" + syncDone + ",\"total\":" + syncTotal
                + ",\"message\":\"" + msg + "\"}";
    }

    /** Meldung des letzten Abgleichs loeschen (nachdem die Oberflaeche sie gezeigt hat). */
    @android.webkit.JavascriptInterface
    public void clearSyncMessage() {
        syncMessage = null;
    }

    /** Oberfläche meldet den Zustand der inneren Blätter: true heißt, keines ist
     *  weiter unten gescrollt, und der Zug von oben darf eine Aktualisierung starten. */
    @android.webkit.JavascriptInterface
    public void setListTop(boolean top) {
        listTop = top;
    }

    /** Öffnet die Freigabeseite von Health Connect. */
    @JavascriptInterface
    public String requestSteps() {
        if (!(ctx instanceof Activity)) return "noactivity";
        if (!Health.available(ctx)) return "unavailable";
        // Ist die Freigabeseite nicht da, führt der Knopf in den Store statt ins Nichts.
        if (!Health.appInstalled(ctx)) {
            Health.request((Activity) ctx);
            return "missing";
        }
        Health.request((Activity) ctx);
        return "ok";
    }

    /**
     * Liest die Schritte des Tages im Hintergrund. Die Oberfläche fragt im Takt von
     * wenigen Sekunden neu ab, deshalb reicht es, die Abfrage anzustoßen.
     */
    private void ensureSteps(final long from, final long to) {
        if (!Health.granted(ctx)) { stepsError = "denied"; stepsAggError = "denied"; return; }
        long now = System.currentTimeMillis();
        boolean sameDay = steps != null && stepsFrom == from;
        // Rohdaten fuer die Verteilung: nur verwenden, wenn sie zu DIESEM Tag gehoeren.
        boolean sameDayRead = steps != null && stepsFrom == from;
        if (!stepsLoading && !(sameDayRead && now - stepsAt < 60000)) {
            stepsLoading = true;
            Health.read(ctx, from, to, new Health.Callback() {
                public void done(List<Health.Chunk> chunks, String error) {
                    stepsLoading = false;
                    stepsAt = System.currentTimeMillis();
                    stepsFrom = from;
                    if (error != null) { stepsError = error; steps = null; return; }
                    stepsError = null;
                    steps = chunks;
                    long sum = 0;
                    for (Health.Chunk h : chunks) sum += h.count;
                    stepsRead.put(from, chunks.size() + "/" + sum);
                }
            });
        }

        // Tagessumme: je Tag getrennt ablegen, damit ein Wechsel des angezeigten Tages
        // die Antwort nicht mehr ueberschreibt.
        Long cached = AGG_BY_DAY.get(from);
        Long seen = AGG_SEEN_AT.get(from);
        boolean fresh = cached != null && seen != null && now - seen < 60000;
        if (!fresh && AGG_LOADING.add(from)) {
            Health.readTotal(ctx, from, to, new Health.Callback() {
                public void done(List<Health.Chunk> chunks, String error) {
                    AGG_LOADING.remove(from);
                    if (error != null || chunks == null || chunks.isEmpty()) {
                        stepsAggError = error;
                        return;
                    }
                    stepsAggError = null;
                    long next = chunks.get(0).count;
                    Long prev = AGG_BY_DAY.get(from);
                    Long prevAt = AGG_SEEN_AT.get(from);
                    long mine = System.currentTimeMillis();
                    // Ausreisser nach oben verwerfen — jetzt aber je Tag, nicht global.
                    if (prev != null && prevAt != null && next > prev + Math.max(500, prev / 2)
                            && mine - prevAt < 120000) {
                        Log.w("HC", "spike ignored for " + from + ": " + next + " after " + prev);
                        return;
                    }
                    AGG_BY_DAY.put(from, next);
                    AGG_SEEN_AT.put(from, mine);
                }
            });
        }
    }

    /** Tagessumme fuer den Tag, der bei {@code dayStart} beginnt; -1 wenn unbekannt. */
    private long aggFor(long dayStart) {
        Long v = AGG_BY_DAY.get(dayStart);
        if (v == null) return -1;
        stepsAgg = v;
        return v;
    }


    /** Schritte in einem Zeitfenster, -1 wenn unbekannt. */
    private long stepsBetween(long from, long to, java.util.List<long[]> rows) {
        long day = dayStartOf(from);
        long sum = 0;
        if (!rows.isEmpty()) {
            // Anteilig: Ein Record, der nur zur Haelfte in den Abschnitt faellt, zaehlt
            // zur Haelfte — sonst bekaeme ein kurzer Halt die Schritte einer Stunde.
            for (long[] r : rows) {
                long a = Math.max(from, r[0]);
                long b = Math.min(to, r[1]);
                if (b <= a) continue;
                sum += Math.round((double) r[2] * (b - a) / (double) (r[1] - r[0]));
            }
            return sum;
        }
        // Noch keine Records gespeichert: auf den alten Weg zurueckfallen, aber nur,
        // wenn der Cache zu diesem Tag gehoert.
        if (steps != null && (stepsFrom == day || stepsFrom == from)) {
            return Health.share(steps, from, to);
        }
        return -1;
    }

    /** Lokale Mitternacht des Tages, in dem {@code ts} liegt. */
    private static long dayStartOf(long ts) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /**
     * Benennt die Aufenthalte über das Ortsverzeichnis und die eigenen Namen.
     * Die alte Automatik „längster Aufenthalt am Tagesrand ist die eigene Wohnung"
     * ist raus (Flo, 21.12.): auch ein Aufenthalt von über drei Stunden bei der
     * Mutter wäre sonst fälschlich als „Home" benannt worden.
     */
    private void nameStops(List<Places.Item> chain) {
        for (Places.Item it : chain) {
            if (!it.stop) continue;
            // Ein Aufenthalt, dessen Punkte weit streuen, hat keinen brauchbaren Mittelpunkt:
            // dann lieber „Unknown place" als ein Poisson-Name, der hunderte Meter daneben liegt.
            if (it.at.spread <= Places.MAX_SPREAD_M) {
                Places.Place near = Places.nearest(PackPlaces.near(ctx, it.at.lat, it.at.lon, 40), it.at.lat, it.at.lon, 40);
                if (near != null) { it.at.name = near.name; it.at.kind = near.kind; }
            }
        }
        // Own names beat the directory: first the name of this one stay, then the area.
        List<OwnPlaces.Entry> mine = db.ownPlaces();
        List<OwnPlaces.Entry> old = db.oldPlaces();
        List<StayNames.Entry> single = chain.isEmpty() ? new java.util.ArrayList<>()
                : db.stayNames(startOf(chain.get(0)), endOf(chain.get(chain.size() - 1)));
        for (Places.Item it : chain) {
            if (!it.stop) continue;
            StayNames.Entry stay = StayNames.at(single, it.at.start, it.at.end);
            String own = stay != null ? stay.name
                    : OwnPlaces.nameAt(mine, old, it.at.lat, it.at.lon);
            if (!own.isEmpty()) { it.at.name = own; it.at.kind = "own"; }
        }
        for (Places.Item it : chain) {
            if (!it.stop) continue;
            if (it.at.name == null || it.at.name.isEmpty()) it.at.name = Places.UNKNOWN;
        }
    }

    private static long startOf(Places.Item it) { return it.stop ? it.at.start : it.leg.start; }
    private static long endOf(Places.Item it) { return it.stop ? it.at.end : it.leg.end; }

    /**
     * Namensvorschläge für den Editor: eigene Namen und Orte aus dem Kartenpaket im Umkreis
     * von 300 Metern, nach Entfernung sortiert. Damit muss niemand raten, wie ein Ort heißt,
     * und der nächste Vorschlag ist der wahrscheinlichste.
     */
    @JavascriptInterface
    public String suggest(String latS, String lonS) {
        try {
            double lat = Double.parseDouble(latS), lon = Double.parseDouble(lonS);
            java.util.ArrayList<Object[]> hits = new java.util.ArrayList<Object[]>();
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            for (OwnPlaces.Entry e : db.ownPlaces()) {
                double d = Seg.dist(lat, lon, e.lat, e.lon);
                if (d <= 300 && !e.name.isEmpty() && seen.add(e.name)) {
                    hits.add(new Object[]{Double.valueOf(d), e.name, Integer.valueOf(1)});
                }
            }
            for (StayNames.Entry e : db.stayNames()) {
                double d = Seg.dist(lat, lon, e.lat, e.lon);
                if (d <= 300 && !e.name.isEmpty() && seen.add(e.name)) {
                    hits.add(new Object[]{Double.valueOf(d), e.name, Integer.valueOf(1)});
                }
            }
            for (Places.Place p : PackPlaces.near(ctx, lat, lon, 300)) {
                if (p.name == null || p.name.isEmpty() || seen.contains(p.name)) continue;
                double d = Seg.dist(lat, lon, p.lat, p.lon);
                if (d <= 300) {
                    hits.add(new Object[]{Double.valueOf(d), p.name, Integer.valueOf(0)});
                    seen.add(p.name);
                }
            }
            hits.sort(new java.util.Comparator<Object[]>() {
                public int compare(Object[] a, Object[] b) {
                    return Double.compare(((Double) a[0]).doubleValue(), ((Double) b[0]).doubleValue());
                }
            });
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < hits.size() && i < 8; i++) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("name", (String) hits.get(i)[1]);
                o.put("dist", Math.round(((Double) hits.get(i)[0]).doubleValue()));
                o.put("own", ((Integer) hits.get(i)[2]).intValue());
                out.put(o);
            }
            return out.toString();
        } catch (Throwable t) {
            Log.w("SUGGEST", "failed: " + t);
            return "[]";
        }
    }

    /**
     * Names one stay, given by the time span of its row. An empty name deletes the name of
     * this stay. Other stays keep theirs, also at the same place and on the same day.
     */
    @JavascriptInterface
    public String setStayName(String startS, String endS, String latS, String lonS, String name) {
        try {
            long start = Long.parseLong(startS), end = Long.parseLong(endS);
            if (end <= start) throw new IllegalArgumentException("empty span");
            db.nameStay(start, end, Double.parseDouble(latS), Double.parseDouble(lonS), name);
            invalidateDayCache();
            Log.w("PLACE", "stay " + start + ((name == null || name.trim().isEmpty())
                    ? " name deleted" : " named " + name.trim()));
            return "ok";
        } catch (Exception e) {
            Log.w("PLACE", "rename failed: " + e);
            return "bad";
        }
    }

    // ---- Kartenpakete ------------------------------------------------------

    /** The installed areas. */
    @JavascriptInterface
    public String packs() {
        return Packs.list(ctx);
    }

    /** 1, wenn der Kachelindex des Pakets fertig ist, sonst 0. */
    @JavascriptInterface
    public String packTiles(String id) {
        boolean ok = Tiles.ready(ctx, id);
        // Die Oberflaeche fragt das im Sekundentakt. Eine Statistik je Aufruf zaehlt
        // 874.000 Zeilen und sperrt dabei die Datenbank ("database is locked", im Log
        // vom 17.12. zu sehen). Deshalb nur einmal je Paket und Sitzung.
        if (ok && !statsLogged.contains(id)) {
            statsLogged.add(id);
            Log.w("TILES", id + ": " + Tiles.stats(ctx, id));
        }
        return ok ? "1" : "0";
    }

    /** Pakete, deren Index-Statistik schon im Protokoll steht. */
    private final java.util.HashSet<String> statsLogged = new java.util.HashSet<>();

    /** Läuft gerade ein Indexbau? */
    private static volatile String tilesBuilding = null;

    /**
     * Baut den Kachelindex für ein bereits installiertes Paket nach. Nötig, weil der
     * Index beim Download entsteht: ein Paket, das vor dieser Version geladen wurde,
     * hat keinen — und ohne Index lässt sich ein 250-MB-Paket nicht zeichnen.
     * Läuft im Hintergrund, ein Paket nach dem anderen.
     */
    @JavascriptInterface
    public String prepareTiles(String id) {
        if (!PackIds.valid(id)) return "badid";
        if (Tiles.ready(ctx, id)) return "ready";
        if (tilesBuilding != null) return "busy:" + tilesBuilding;
        final String pack = id;
        final Context appCtx = ctx.getApplicationContext();
        tilesBuilding = pack;
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.io.File f = Packs.file(appCtx, pack);
                    long mb = f.length() / 1048576;
                    Log.w("TILES", "building index for " + pack + " (" + mb + " MB)");
                    Tiles.build(appCtx, pack, f);
                } catch (Exception e) {
                    Log.w("TILES", "prepare " + pack + " failed: " + e);
                } finally {
                    tilesBuilding = null;
                }
            }
        }, "tiles-build").start();
        return "started";
    }

    /** Laeuft gerade ein Indexbau, und fuer welches Paket? */
    @JavascriptInterface
    public String tilesState() {
        if (tilesBuilding != null) return "building:" + tilesBuilding;
        return "idle";
    }

    @JavascriptInterface
    public String deletePack(String id) {
        return Packs.delete(ctx, id) ? "ok" : "no";
    }

    /** Sources of the station lists with their licences, for the attribution. */
    @JavascriptInterface
    public String stationSources() {
        org.json.JSONArray out = new org.json.JSONArray();
        try {
            // Feeds of one publisher under the same terms share a line, with the newest day.
            java.util.Map<String, Stations.Feed> one = new java.util.LinkedHashMap<>();
            for (Stations.Feed f : Stations.current().feeds()) {
                String k = f.name + "\t" + f.licence + "\t" + f.licenceUrl + "\t" + f.note;
                Stations.Feed o = one.get(k);
                if (o == null || f.retrieved.compareTo(o.retrieved) > 0) one.put(k, f);
            }
            for (Stations.Feed f : one.values()) {
                out.put(new org.json.JSONObject().put("source", f.source).put("name", f.name)
                        .put("licence", f.licence).put("url", f.licenceUrl)
                        .put("retrieved", f.retrieved).put("note", f.note));
            }
        } catch (org.json.JSONException e) {
            Log.w("STATIONS", "sources failed: " + e);
        }
        return out.toString();
    }

    /** Katalog der Gebiete, die zum Herunterladen bereitstehen. */
    @JavascriptInterface
    public String catalog() {
        return Fetcher.catalogCache();
    }

    /** Stößt das Laden des Katalogs an; die Oberfläche fragt danach im Takt. */
    @JavascriptInterface
    public String refreshCatalog() {
        if (!Fetcher.configured()) return "noserver";
        Fetcher.catalog(ctx, new Fetcher.Callback() {
            public void done(String result, String error) { }
        });
        return "started";
    }

    @JavascriptInterface
    public String downloadPack(String id) {
        if (!PackIds.valid(id)) return "badid";
        if (!Fetcher.configured()) return "noserver";
        Fetcher.download(ctx, id, new Fetcher.Callback() {
            public void done(String result, String error) { }
        });
        return "ok";
    }

    @JavascriptInterface
    public String downloadState() {
        return Fetcher.stateJson();
    }

    /** Den Tag als Datei teilen — für andere Apps oder einen Bot. */
    @JavascriptInterface
    public void exportDay(String format) { exportDay(format, null); }

    public void exportDay(String format, String date) { exportRange(format, date, 1); }

    /**
     * Teilt einen Zeitraum als echte Datei. Vorher ging der Tagesexport als
     * Textblase raus: bei vielen Punkten sprengte das den Binder-Puffer
     * (Review N8), und ein Bot konnte damit nichts anfangen.
     */
    @JavascriptInterface
    public void exportRange(String format, String fromDate, int days) {
        if (!(ctx instanceof Activity)) return;
        final Activity act = (Activity) ctx;
        final String name = Export.fileName(format, fromDate, days);
        try {
            String text = Export.range(db, format, fromDate, days);
            java.io.File f = new java.io.File(ctx.getCacheDir(), name);
            java.io.FileWriter w = new java.io.FileWriter(f, false);
            try { w.write(text); } finally { w.close(); }
            shareFile(act, name, ShareFiles.mime(name), "Export");
            Log.w("EXPORT", "file written (" + name + ", " + text.length() + " bytes)");
        } catch (Exception e) {
            Log.w("EXPORT", "failed: " + e);
        }
    }

    /** One backup at a time: two runs would write the same file. */
    private static final java.util.concurrent.atomic.AtomicBoolean backingUp =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Full backup as one ZIP: both databases plus every photo, audio and note file. It runs
     * on its own thread, because photos can make it large and this call blocks the page.
     */
    @JavascriptInterface
    public void backup() {
        if (!(ctx instanceof Activity)) return;
        final Activity act = (Activity) ctx;
        if (!backingUp.compareAndSet(false, true)) {
            toast(act, "The backup is still being prepared.");
            return;
        }
        toast(act, "Preparing the backup\u2026");
        new Thread(() -> {
            try {
                writeBackup(act);
            } catch (Exception e) {
                Log.w("BACKUP", "failed: " + e);
                toast(act, String.valueOf(e).contains("ENOSPC")
                        ? "Not enough storage for the backup." : "The backup could not be created.");
            } finally {
                backingUp.set(false);
            }
        }, "backup").start();
    }

    private void writeBackup(Activity act) throws Exception {
        final String name = "thru-backup-"
                + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date()) + ".zip";
        // Earlier backups stay in the cache after sharing; with photos they take real space.
        java.io.File[] old = ctx.getCacheDir().listFiles((d, n) -> n.startsWith("thru-backup-"));
        if (old != null) for (java.io.File f : old) f.delete();
        // PRAGMA mit Ergebnis läuft über rawQuery; execSQL wirft dafür einen Fehler.
        android.database.Cursor ck = db.getWritableDatabase().rawQuery("PRAGMA wal_checkpoint(FULL)", null);
        ck.moveToFirst();
        ck.close();
        JournalDb jdb = new JournalDb(ctx);
        android.database.Cursor cj = jdb.getWritableDatabase().rawQuery("PRAGMA wal_checkpoint(FULL)", null);
        cj.moveToFirst();
        cj.close();
        jdb.close();
        java.io.File dst = new java.io.File(ctx.getCacheDir(), name);
        java.util.List<String> files = NotesBackup.write(dst, ctx.getDatabasePath("timeline.db"),
                ctx.getDatabasePath("journal.db"), ctx.getFilesDir());
        int photos = 0, audio = 0;
        for (String f : files) {
            if (f.contains("/images/")) photos++;
            else if (f.contains("/audio/")) audio++;
        }
        Log.w("BACKUP", "written " + name + " (" + dst.length() + " bytes, " + photos + " photos, "
                + audio + " audio, " + (files.size() - photos - audio) + " notes)");
        shareFile(act, name, ShareFiles.mime(name), "Backup");
    }

    private static void toast(Activity act, String text) {
        act.runOnUiThread(() ->
                android.widget.Toast.makeText(act, text, android.widget.Toast.LENGTH_SHORT).show());
    }

    /** Gemeinsamer Weg nach draußen: Datei über den eigenen Provider teilen. */
    private void shareFile(final Activity act, final String name, final String mime, final String title) {
        act.runOnUiThread(new Runnable() {
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(mime);
                    i.putExtra(Intent.EXTRA_SUBJECT, "thru " + name);
                    i.putExtra(Intent.EXTRA_STREAM, ShareFiles.uriFor(name));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Intent c = Intent.createChooser(i, title);
                    c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    act.startActivity(c);
                } catch (Exception e) {
                    Log.w("SHARE", "failed: " + e);
                }
            }
        });
    }

    // ---- Lieblingsorte ------------------------------------------------------

    /**
     * Lieblingsorte samt Statistik der letzten sieben Tage: wie oft und wie lange
     * man dort war. Zeit zählt nur, solange die Ortung lückenlos im Radius bleibt
     * (Lücken über 15 Minuten ergeben einen neuen Besuch).
     */
    @JavascriptInterface
    public String favoritesJson() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            java.util.List<String[]> favs = db.favorites();
            long now = System.currentTimeMillis();
            long from = Export.span(null)[0] - 6 * 86400000L;
            java.util.List<Seg.P> week = db.range(from, now);
            for (String[] f : favs) {
                double lat = Double.parseDouble(f[2]), lon = Double.parseDouble(f[3]);
                int radius = Integer.parseInt(f[4]);
                long secs = 0;
                int visits = 0;
                long firstHit = -1, lastHit = -1, prevHit = -1;
                for (Seg.P p : week) {
                    if (Seg.dist(lat, lon, p.lat, p.lon) > radius) continue;
                    if (prevHit > 0 && p.ts - prevHit > 15 * 60000L) {
                        if (lastHit - firstHit >= 180000L) { secs += (lastHit - firstHit) / 1000; visits++; }
                        firstHit = p.ts;
                    }
                    if (firstHit < 0) firstHit = p.ts;
                    lastHit = p.ts;
                    prevHit = p.ts;
                }
                if (firstHit > 0 && lastHit - firstHit >= 180000L) {
                    secs += (lastHit - firstHit) / 1000;
                    visits++;
                }
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", Long.parseLong(f[0]));
                o.put("name", f[1] == null ? "" : f[1]);
                o.put("lat", round5(lat));
                o.put("lon", round5(lon));
                o.put("radius", radius);
                o.put("secs", secs);
                o.put("visits", visits);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            Log.w("FAV", "json failed: " + e);
            return "[]";
        }
    }

    @JavascriptInterface
    public String addFavorite(String name, String lat, String lon, int radius) {
        try {
            double la = Double.parseDouble(lat), lo = Double.parseDouble(lon);
            // Doppelte Anlage verhindern: derselbe Name im Umkreis von 100 m ist
            // derselbe Ort — der Stern wurde dann mehrfach getippt (Log 16.12.).
            for (String[] f : db.favorites()) {
                if (Seg.dist(la, lo, Double.parseDouble(f[2]), Double.parseDouble(f[3])) < 100
                        && (f[1] == null ? "" : f[1]).equalsIgnoreCase(name == null ? "" : name.trim())) {
                    Log.w("FAV", "already there: '" + name + "' id=" + f[0]);
                    return f[0];
                }
            }
            long id = db.putFavorite(name, la, lo, radius, OwnPlaces.MANUAL);
            invalidateDayCache();
            Log.w("FAV", "added '" + name + "' r=" + radius + " id=" + id);
            return String.valueOf(id);
        } catch (Exception e) {
            Log.w("FAV", "add failed: " + e);
            return "-1";
        }
    }

    @JavascriptInterface
    public void delFavorite(String id) {
        try {
            long key = Long.parseLong(id);
            // Only the listed entry goes. An auto name or a row of the old name table
            // underneath it labels the stay again.
            db.delFavorite(key);
            Log.w("FAV", "deleted id=" + id);
            invalidateDayCache();
        } catch (Exception e) {
            Log.w("FAV", "delete failed: " + e);
        }
    }

    // ---- Von Hand verknüpfte Wege -------------------------------------------

    /** Zwei Wege als einen Zug markieren (Startzeiten der beiden Stücke). */
    @JavascriptInterface
    public String linkLegs(String aStart, String bStart) {
        try {
            db.putLegLink(Long.parseLong(aStart), Long.parseLong(bStart));
            invalidateDayCache();
            Log.w("LINK", "legs " + aStart + " + " + bStart + " linked");
            return "ok";
        } catch (Exception e) {
            Log.w("LINK", "link failed: " + e);
            return "bad";
        }
    }

    /**
     * Eine Lücke ohne GPS gehört zu einem Aufenthalt: Zeit und Schritte zählen dann zum Ort,
     * die Lücke erscheint nicht mehr als eigene Bewegung. Eine manuelle Zuordnung für diesen
     * Zeitraum wird dabei entfernt.
     */
    @JavascriptInterface
    public String attachGap(String gapStartStr, String stopStartStr) {
        try {
            long gap = Long.parseLong(gapStartStr);
            long stop = Long.parseLong(stopStartStr);
            db.putGapAttach(gap, stop);
            db.clearFix(gap, gap + 1);
            invalidateDayCache();
            Log.w("GAP", "gap " + gap + " attached to stop " + stop);
            return "ok";
        } catch (Exception e) {
            Log.w("GAP", "attach failed: " + e);
            return "bad";
        }
    }

    /** Zwei Aufenthalte als einen Besuch markieren (Startzeiten der beiden Stücke). */
    @JavascriptInterface
    public String linkStops(String aStart, String bStart) {
        try {
            db.putStopLink(Long.parseLong(aStart), Long.parseLong(bStart));
            invalidateDayCache();
            Log.w("LINK", "stops " + aStart + " + " + bStart + " linked");
            return "ok";
        } catch (Exception e) {
            Log.w("LINK", "stop link failed: " + e);
            return "bad";
        }
    }

    /** Verknüpfung zweier Aufenthalte wieder lösen. */
    @JavascriptInterface
    public String unlinkStops(String aStart, String bStart) {
        try {
            db.delStopLink(Long.parseLong(aStart), Long.parseLong(bStart));
            invalidateDayCache();
            Log.w("LINK", "stops " + aStart + " + " + bStart + " unlinked");
            return "ok";
        } catch (Exception e) {
            return "bad";
        }
    }

    /** Verknüpfung zweier Wege wieder lösen. */
    @JavascriptInterface
    public String unlinkLegs(String aStart, String bStart) {
        try {
            db.delLegLink(Long.parseLong(aStart), Long.parseLong(bStart));
            invalidateDayCache();
            Log.w("LINK", "legs " + aStart + " + " + bStart + " unlinked");
            return "ok";
        } catch (Exception e) {
            return "bad";
        }
    }

    /**
     * Verschmilzt von Hand verknüpfte Wege in der Kette: Strecke addieren, Zeit spannen.
     * Der Aufruf steht vor dem Aufbau der Antwort, damit die Oberfläche die Verschmelzung
     * ohne Zusatzwissen sieht.
     */
    private void applyLegLinks(java.util.List<Places.Item> chain, long dayEnd) {
        // Ein einzelner Eintrag reicht: er kann mit der Lücke danach verknüpft sein.
        if (chain == null || chain.isEmpty()) return;
        java.util.List<long[]> links = db.legLinks();
        int merged = LegLinks.apply(chain, links, dayEnd);
        if (merged > 0) Log.w("LINK", "merged " + merged + " link(s)");
    }

    /**
     * Fasst von Hand verknüpfte Aufenthalte zusammen. Das passiert NACH den Wegen:
     * erst werden Wege verschmolzen, danach können zwei Aufenthalte direkt
     * nebeneinander stehen bleiben und zu einem Besuch werden.
     */
    private void applyStopLinks(java.util.List<Places.Item> chain) {
        if (chain == null || chain.size() < 2) return;
        java.util.List<long[]> links = db.stopLinks();
        int merged = StopLinks.apply(chain, links);
        if (merged > 0) Log.w("LINK", "merged " + merged + " place link(s)");
    }

    // ---- Trainingsmarken (nur Testphase) ------------------------------------

    /** Beurteilung eines Eintrags ablegen; leerer Beschluss loescht sie wieder. */
    @JavascriptInterface
    public String setLabel(String start, String end, String kind, String verdict, String note,
                           String lat, String lon) {
        try {
            if (verdict == null || verdict.isEmpty()) {
                db.delLabel(Long.parseLong(start));
                Log.w("TRAIN", "cleared " + start);
                return "ok";
            }
            db.putLabel(Long.parseLong(start), Long.parseLong(end), kind,
                    verdict, note == null ? "" : note,
                    lat.isEmpty() ? 0 : Double.parseDouble(lat),
                    lon.isEmpty() ? 0 : Double.parseDouble(lon));
            Log.w("TRAIN", kind + " " + start + " -> " + verdict
                    + (note == null || note.isEmpty() ? "" : " (" + note + ")"));
            return "ok";
        } catch (Exception e) {
            Log.w("TRAIN", "setLabel failed: " + e);
            return "bad";
        }
    }

    /** Marken eines Tages als JSON: Start -> Beschluss. */
    @JavascriptInterface
    public String dayLabels(int year, int month, int dayOfMonth) {
        try {
            Calendar c = Calendar.getInstance();
            c.set(year, month, dayOfMonth, 0, 0, 0);
            c.set(Calendar.MILLISECOND, 0);
            long from = c.getTimeInMillis();
            long to = from + 24L * 3600 * 1000;
            org.json.JSONObject o = new org.json.JSONObject();
            for (String[] r : db.labels(from, to)) {
                org.json.JSONObject it = new org.json.JSONObject();
                it.put("end", Long.parseLong(r[1]));
                it.put("kind", r[2]);
                it.put("verdict", r[3]);
                it.put("note", r[4]);
                o.put(r[0], it);
            }
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Alle Marken als CSV — zum Weitergeben an die Auswertung. */
    @JavascriptInterface
    public String exportLabels() {
        try {
            java.util.List<String[]> all = db.labels(0, Long.MAX_VALUE);
            StringBuilder sb = new StringBuilder();
            sb.append("start,end,kind,verdict,note,lat,lon,created\n");
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
            for (String[] r : all) {
                sb.append(f.format(new java.util.Date(Long.parseLong(r[0])))).append(',')
                  .append(f.format(new java.util.Date(Long.parseLong(r[1])))).append(',')
                  .append(r[2]).append(',').append(r[3]).append(',')
                  .append(r[4].replace(",", ";")).append(',')
                  .append(r[5]).append(',').append(r[6]).append(',')
                  .append(f.format(new java.util.Date(Long.parseLong(r[7])))).append('\n');
            }
            // Datei teilen, wie beim Log — sonst landet die Tabelle als Textblock im Chat.
            final String text = sb.toString();
            final String name = "thru-training-" + Log.stamp().replace(' ', '_').replace(':', '-') + ".csv";
            java.io.File f2 = new java.io.File(ctx.getCacheDir(), name);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f2);
            out.write(text.getBytes("UTF-8"));
            out.close();
            String r = shareFile(name, text, "text/csv");
            Log.w("TRAIN", "export " + all.size() + " labels");
            return r;
        } catch (Exception e) {
            Log.w("TRAIN", "export failed: " + e);
            return "bad";
        }
    }

    /** Teilt eine Datei aus dem Cache (oder den Text, wenn das Teilen scheitert). */
    private String shareFile(final String name, final String text, final String mime) {
        if (!(ctx instanceof Activity)) return "no-activity";
        final Activity act = (Activity) ctx;
        act.runOnUiThread(new Runnable() {
            public void run() {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(mime);
                    i.putExtra(Intent.EXTRA_SUBJECT, name);
                    i.putExtra(Intent.EXTRA_STREAM, ShareFiles.uriFor(name));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    act.startActivity(Intent.createChooser(i, "thru. training"));
                } catch (Exception e) {
                    Log.w("TRAIN", "share failed: " + e);
                }
            }
        });
        return "ok";
    }

    // ---- Aufnahmeprofil -----------------------------------------------------

    /** Aktives Profil: sparsam, normal oder genau. */
    @JavascriptInterface
    public String getProfile() {
        return TrackService.profileOf(
                ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE));
    }

    /** Letzte bekannte Position; Anker für „Add here" bei den Lieblingsorten. */
    @JavascriptInterface
    public String lastPoint() {
        Seg.P p = db.last();
        if (p == null || (p.lat == 0 && p.lon == 0)) return "{}";
        return "{\"lat\":\"" + round5(p.lat) + "\",\"lon\":\"" + round5(p.lon) + "\",\"ts\":" + p.ts + "}";
    }

    @JavascriptInterface
    public void setProfile(String name) {
        TrackService.setProfile(ctx, name);
        Log.w("PROFILE", "set to " + getProfile());
    }

    // ---- Monatsübersicht ----------------------------------------------------

    /**
     * Ein Tag je Tag des Monats mit gefahrener Strecke und Punktzahl — die
     * Grundlage der Heatmap. Die Strecke ist die Summe der Wege, also dieselbe
     * Zahl wie in der Tagesansicht.
     */
    @JavascriptInterface
    public String monthSummary(String ym) {
        try {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM", Locale.US);
            fmt.setLenient(false);
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTime(fmt.parse(ym == null || ym.length() != 7 ? "2026-01" : ym));
            int maxDay = c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
            org.json.JSONArray out = new org.json.JSONArray();
            double monthKm = 0;
            int activeDays = 0;
            for (int d = 1; d <= maxDay; d++) {
                java.util.Calendar x = (java.util.Calendar) c.clone();
                x.set(java.util.Calendar.DAY_OF_MONTH, d);
                x.set(java.util.Calendar.HOUR_OF_DAY, 0);
                x.set(java.util.Calendar.MINUTE, 0);
                x.set(java.util.Calendar.SECOND, 0);
                x.set(java.util.Calendar.MILLISECOND, 0);
                long from = x.getTimeInMillis();
                long to = Days.next(from);
                // Building a day costs as much as showing it. A day is built again only after
                // new points, a change by the user, new station lists or place names.
                int n = db.count(from, to);
                double m = 0;
                if (n > 0) {
                    String key = n + "|" + Db.edits() + "|" + Stations.generation() + "|" + PackPlaces.generation();
                    Object[] hit = monthCache.get(from);
                    if (hit == null || !hit[0].equals(key)) {
                        for (Places.Item it : chainBetween(from, to, db.range(from, to))) if (!it.stop) m += it.leg.dist;
                        monthCache.put(from, hit = new Object[]{key, m});
                    }
                    m = (Double) hit[1];
                }
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("d", d);
                o.put("km", Math.round(m / 100.0) / 10.0);
                o.put("n", n);
                out.put(o);
                monthKm += m;
                if (n > 0) activeDays++;
            }
            org.json.JSONObject res = new org.json.JSONObject();
            res.put("ym", ym);
            res.put("days", out);
            res.put("km", Math.round(monthKm / 100.0) / 10.0);
            res.put("active", activeDays);
            return res.toString();
        } catch (Exception e) {
            Log.w("MONTH", "summary failed: " + e);
            return "{}";
        }
    }

    // ---- Für die API anderer Apps ------------------------------------------

    /**
     * Tageskette aus bereits geladenen Punkten, samt Handkorrekturen und Namen.
     * Der Provider reicht das Ergebnis an fremde Apps weiter; deshalb dieselbe
     * Rechnung wie in der Oberfläche, damit beide dasselbe zeigen.
     */
    public List<Places.Item> chainBetween(long start, long end, List<Seg.P> pts) {
        List<Seg.S> segs = Seg.build(pts);
        applyFixes(segs, start, end);
        List<Places.Item> chain = Places.build(segs, pts);
        nameStops(chain);
        Places.mergeSamePlace(chain);
        Places.nameAtStations(chain, Stations.current());
        return chain;
    }

    /** Schritte aus dem Zwischenspeicher der App; -1, solange nichts gelesen wurde. */
    public long cachedSteps(long from, long to) {
        return stepsBetween(from, to, db.healthChunks(dayStartOf(from)));
    }

    /** Stößt das Lesen der Schritte an, damit ein späterer Aufruf Werte hat. */
    public void warmSteps(long from, long to) {
        ensureSteps(from, to);
    }

    /** Wahr, wenn der Zeitraum an der heutigen Mitternacht beginnt. */
    private static boolean isToday(long fromMs) {
        long now = System.currentTimeMillis();
        return fromMs <= now && now < Days.next(fromMs);
    }

    // ---- Aufbau der Tagesantwort -------------------------------------------

    /**
     * Cache der Tagesantwort, je Tag ein Eintrag: Startseite und Kalender fragen
     * abwechselnd zwei Tage ab. Die Oberfläche fragt im Vier-Sekunden-Takt; ohne Cache
     * werden DB-Abfrage, Segmentierung, Ortskette, Namen und JSON jedes Mal neu
     * gerechnet — bei 4.000 Punkten am Tag war das der größte Einzelposten (Review N9).
     * Der Schlüssel enthält alles, was das Ergebnis ändern kann; Schreibzugriffe
     * (Name, Korrektur) leeren den Cache sofort.
     */
    private final java.util.Map<Long, String[]> dayCache =
            new java.util.LinkedHashMap<Long, String[]>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Long, String[]> e) {
                    return size() > 8;
                }
            };
    /** Distance per day of the month view: {key, metres}. */
    private final java.util.Map<Long, Object[]> monthCache = new java.util.HashMap<>();
    /** Fingerprint of the step records last read for a day; they may arrive after the build. */
    private final java.util.Map<Long, String> stepsRead = new java.util.concurrent.ConcurrentHashMap<>();
    /** Merker für die letzte Protokollzeile der Schrittverteilung. */
    private static String lastStepsLog = null;

    private void invalidateDayCache() {
        synchronized (dayCache) { dayCache.clear(); }
    }

    private String dayJson(int year, int month, int dayOfMonth) {
        try {
            Calendar c = Calendar.getInstance();
            c.set(year, month, dayOfMonth, 0, 0, 0);
            c.set(Calendar.MILLISECOND, 0);
            long from = c.getTimeInMillis();
            boolean live = isToday(from);
            // Steps arrive without a new point. The call is limited to once a minute, and
            // only a changed number changes the key.
            if (live) ensureSteps(from, Days.next(from));
            // Only the points of this day: a new one today leaves the other days alone.
            Seg.P last = live ? db.last() : null;
            long lastTs = last == null ? 0 : last.ts;
            // Der Aufnahmezustand gehoert in den Schluessel: sonst liefert der Cache nach
            // dem Druck auf Start weiter "off", obwohl der Dienst laeuft.
            String key = from + "|" + db.count(from, Days.next(from)) + "|" + lastTs + "|" + AGG_BY_DAY.get(from)
                    + "|" + Db.edits() + "|" + Db.healthEdits() + "|" + stepsRead.get(from)
                    + "|" + bgGranted() + "|" + stepsState() + "|" + (TrackService.isRunning() ? "1" : "0")
                    + "|" + Stations.generation() + "|" + PackPlaces.generation();
            synchronized (dayCache) {
                String[] hit = dayCache.get(from);
                if (hit != null && hit[0].equals(key)) return hit[1];
            }
            String json = dayJsonUnsafe(year, month, dayOfMonth);
            synchronized (dayCache) { dayCache.put(from, new String[]{key, json}); }
            return json;
        } catch (Throwable t) {
            // Früher führte jeder Fehler hier dazu, dass die Oberfläche erfundene
            // Beispieldaten anzeigte — von echten Daten nicht zu unterscheiden.
            // Jetzt wird der Fehler protokolliert und als Feld zurückgegeben.
            Log.w("DAY", "building the day failed: " + t);
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < Math.min(6, st.length); i++) Log.w("DAY", "  at " + st[i]);
            return errorJson(year, month, dayOfMonth, t);
        }
    }

    private String errorJson(int year, int month, int dayOfMonth, Throwable t) {
        Calendar from = Calendar.getInstance();
        from.set(year, month, dayOfMonth, 0, 0, 0);
        from.set(Calendar.MILLISECOND, 0);
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(from.getTime()));
            o.put("error", String.valueOf(t));
            o.put("running", TrackService.isRunning());
            o.put("bg", bgGranted());
            o.put("points", 0);
            o.put("segments", new org.json.JSONArray());
            o.put("chain", new org.json.JSONArray());
            o.put("path", new org.json.JSONArray());
            o.put("stepsState", "unavailable");
            org.json.JSONObject totals = new org.json.JSONObject();
            totals.put("walk", 0); totals.put("run", 0); totals.put("cycle", 0);
            totals.put("drive", 0); totals.put("transit", 0); totals.put("still", 0); totals.put("unknown", 0);
            o.put("totals", totals);
            o.put("corrected", 0);
            return o.toString();
        } catch (org.json.JSONException e) {
            return "{\"error\":\"day failed\",\"chain\":[],\"segments\":[],\"path\":[]}";
        }
    }

    /** Fahrten tragen keine Schritte (Flo, 21.12.). Der Zähler ihres Zeitraums
     *  wandert in den nächsten Bewegungsabschnitt oder Aufenthaltsort; ist daneben
     *  keiner, in den vorherigen Aufenthaltsort. Lücken und Stand bleiben unberührt.
     *  Liefert die Schrittzahl zielloser Fahrten — sie entfallen aus der Ausgabe und
     *  werden der zugeordneten Summe entzogen (F3, „Rest zählt als unzugeordnet“). */
    private static long moveDriveSteps(java.util.List<org.json.JSONObject> items,
                                      java.util.List<Long> raw) {
        long dropped = 0;
        for (int i = 0; i < items.size(); i++) {
            org.json.JSONObject it = items.get(i);
            String m = it.optString("mode", "");
            if (!Seg.DRIVE.equals(m) && !Seg.TRANSIT.equals(m) && !Seg.CYCLE.equals(m)) continue;
            long s = it.optLong("steps", 0);
            if (s <= 0) continue;
            int target = -1;
            for (int j = i + 1; j < items.size(); j++) {
                org.json.JSONObject o = items.get(j);
                String mj = o.optString("mode", "");
                if (Seg.WALK.equals(mj) || Seg.RUN.equals(mj) || o.optInt("stop", 0) != 0) {
                    target = j;
                    break;
                }
            }
            if (target < 0) {
                for (int j = i - 1; j >= 0; j--) {
                    if (items.get(j).optInt("stop", 0) != 0) { target = j; break; }
                }
            }
            if (target < 0) {
                Log.w("DAY", "drive steps without target: " + s + " at " + it.optLong("start"));
                // F3: Ziellos heißt trotzdem null Schritte auf der Fahrt — der Rest
                // zählt als unzugeordnet (Aufrufstelle zieht ihn aus daySteps heraus).
                dropped += s;
                try {
                    it.put("steps", 0);
                    raw.set(i, 0L);
                } catch (org.json.JSONException e) {
                    Log.w("DAY", "moveDriveSteps failed: " + e);
                }
                continue;
            }
            try {
                it.put("steps", 0);
                raw.set(i, 0L);
                items.get(target).put("steps", items.get(target).optLong("steps", 0) + s);
                raw.set(target, raw.get(target) + s);
            } catch (org.json.JSONException e) {
                Log.w("DAY", "moveDriveSteps failed: " + e);
            }
        }
        return dropped;
    }

    /** A gap with steps is an entry of its own from this length on. */
    private static final long MIN_GAP_MS = 60000;

    private String dayJsonUnsafe(int year, int month, int dayOfMonth) {
        Calendar from = Calendar.getInstance();
        from.set(year, month, dayOfMonth, 0, 0, 0);
        from.set(Calendar.MILLISECOND, 0);
        long start = from.getTimeInMillis();
        // Die Tageslänge ist nicht immer 24 Stunden: an der Zeitumstellung hat ein Tag
        // 23 oder 25 Stunden. Über den Kalender gerechnet stimmen die Grenzen trotzdem.
        java.util.Calendar to = (java.util.Calendar) from.clone();
        to.add(java.util.Calendar.DAY_OF_MONTH, 1);
        long end = to.getTimeInMillis();

        List<Seg.P> pts = db.range(start, end);
        List<Seg.S> segs = Seg.build(pts);
        bridgedMeters = Math.round(Seg.bridged);
        java.util.Map<Seg.S, String> autos = applyFixes(segs, start, end);
        int corrected = 0;
        for (Seg.S s : segs) {
            String a = autos.get(s);
            if (a == null || s.mode == null || !s.mode.equals(a)) corrected++;
        }

        ensureSteps(start, end);
        // Fehlt der Tag in der eigenen Tabelle, wird er im Hintergrund nachgezogen.
        if (db.healthDay(start) == null) {
            HealthDays.sync(ctx, start, Days.next(start), (n, err) -> {
                if (n > 0) {
                    Log.w("HC", "day filled: " + n);
                    invalidateDayCache(); // naechster Aufbau liest den neuen Wert
                }
            });
        }
        List<Places.Item> chain = Places.build(segs, pts);
        nameStops(chain);
        Places.mergeSamePlace(chain);
        applyLegLinks(chain, end);
        applyStopLinks(chain);
        Places.nameAtStations(chain, Stations.current());

        long walk = 0, cycle = 0, drive = 0, transit = 0, still = 0, unknown = 0, run = 0;
        for (Seg.S s : segs) {
            if (Seg.WALK.equals(s.mode)) walk += s.durMs();
            else if (Seg.RUN.equals(s.mode)) run += s.durMs();
            else if (Seg.CYCLE.equals(s.mode)) cycle += s.durMs();
            else if (Seg.DRIVE.equals(s.mode)) drive += s.durMs();
            else if (Seg.TRANSIT.equals(s.mode)) transit += s.durMs();
            else if (Seg.STILL.equals(s.mode)) still += s.durMs();
            else unknown += s.durMs();
        }

        // Die Antwort wird mit echten JSON-Objekten gebaut, nicht mit aneinandergehängten
        // Zeichenketten. Ein einziges unerwartetes Zeichen in einem Ortsnamen hat den
        // handgeschriebenen Aufbau sonst stillschweigend zerstört.
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(from.getTime()));
            o.put("running", TrackService.isRunning());
            o.put("bg", bgGranted());
            o.put("points", pts.size());

            org.json.JSONArray segArr = new org.json.JSONArray();
            for (Seg.S s : segs) {
                org.json.JSONObject j = new org.json.JSONObject();
                String mode = s.mode == null ? Seg.UNKNOWN : s.mode;
                String auto = autos.get(s);
                j.put("mode", mode);
                j.put("auto", auto == null ? mode : auto);
                j.put("start", s.start);
                j.put("end", s.end);
                j.put("dist", Math.round(s.dist));
                segArr.put(j);
            }
            o.put("segments", segArr);

            java.util.List<org.json.JSONObject> chainList = new java.util.ArrayList<>();
            // Read once per build: every stay, leg and gap below lies on this day.
            java.util.List<long[]> chunks = db.healthChunks(start);
            java.util.Map<Long, Long> gapAttach = db.gapAttachments();
            long daySteps = 0;
            java.util.List<Long> rawSteps = new java.util.ArrayList<>();
            for (Places.Item it : chain) {
                org.json.JSONObject j = new org.json.JSONObject();
                if (it.stop) {
                    boolean conf = it.at.name != null && !it.at.name.equals(Places.UNKNOWN);
                    j.put("stop", 1);
                    j.put("name", it.at.name == null ? "" : it.at.name);
                    j.put("conf", conf ? 1 : 0);
                    j.put("kind", it.at.kind == null ? "" : it.at.kind);
                    j.put("start", it.at.start);
                    j.put("end", it.at.end);
                    j.put("lat", round5(it.at.lat));
                    j.put("lon", round5(it.at.lon));
                    long s = stepsBetween(it.at.start, it.at.end, chunks);
                    if (s >= 0) daySteps += s;
                    rawSteps.add(s);
                    j.put("steps", s);
                    j.put("visits", it.at.visits);
                } else {
                    String mode = it.leg.mode == null ? Seg.UNKNOWN : it.leg.mode;
                    j.put("stop", 0);
                    j.put("mode", mode);
                    // Wie sicher der Profilvergleich ist, und welche Art fast gleichauf lag.
                    j.put("conf", Math.round(it.leg.conf * 100) / 100.0);
                    // Zweifel gehoeren ins Log, nicht in die Oberflaeche. Pro Abschnitt nur einmal je Start.
                    if (it.leg.conf < 0.6 && LOGGED_UNSURE.add(it.leg.start)) {
                        Log.w("MODE", "unsure " + mode + " conf=" + Math.round(it.leg.conf * 100) / 100.0
                                + " second=" + it.leg.second + " start=" + it.leg.start);
                    }
                    if (it.leg.second != null) j.put("second", it.leg.second);
                    j.put("start", it.leg.start);
                    j.put("end", it.leg.end);
                    j.put("dist", Math.round(it.leg.dist));
                    // Schritte kommen aus dem Zähler des Systems für den Zeitraum des
                    // Abschnitts. Review N7 hieße: keine Schritte bei Auto oder Rad.
                    // Aufgehoben, weil der Zeitraum den Abschnitt deckt und die
                    // Distanz getrennt bleibt — die Schritte sind echte Schritte,
                    // auch ohne GPS-Signal oder bei Stand zwischen zwei Wegen.
                    long s = stepsBetween(it.leg.start, it.leg.end, chunks);
                    // Schritte werden dem Abschnitt mit seinem Zeitraum zugeordnet,
                    // auch bei Stand oder unklarem Modus: dort kann Gehen ohne GPS-
                    // Signal vorliegen, der Zähler zählt es trotzdem. Auto und Rad
                    // sind keine Ausnahme mehr — die Distanz bleibt der Weg, die
                    // Schritte sind der Zähler des Systems für diesen Zeitraum.
                    daySteps += s >= 0 ? s : 0;
                    rawSteps.add(s);
                    j.put("steps", s);
                    org.json.JSONArray parts = new org.json.JSONArray();
                    for (Seg.S ps : it.leg.parts) {
                        org.json.JSONObject p = new org.json.JSONObject();
                        String pm = ps.mode == null ? Seg.UNKNOWN : ps.mode;
                        String pa = autos.get(ps);
                        p.put("mode", pm);
                        p.put("start", ps.start);
                        p.put("end", ps.end);
                        p.put("dist", Math.round(ps.dist));
                        p.put("auto", pa == null ? pm : pa);
                        // Only transit has a line; a correction to another mode drops it.
                        if (ps.line != null && Seg.TRANSIT.equals(pm)) p.put("line", ps.line);
                        parts.put(p);
                    }
                    j.put("parts", parts);
                    // Nur aus Lücken verknüpft: bleibt eine Lücke ("no GPS"), ohne
                    // Konfidenz; eine von Hand gesetzte Art gilt weiter.
                    if (it.leg.parts.isEmpty()) {
                        String gapMode = fixedMode(it.leg.start, it.leg.end);
                        j.put("mode", gapMode == null ? Seg.UNKNOWN : gapMode);
                        j.put("auto", Seg.UNKNOWN);
                        j.remove("conf");
                        j.put("gap", 1);
                    }
                }
                chainList.add(j);
            }
            // Zeiträume zwischen zwei Einträgen, die der Zähler Schritte enthalten
            // hat, werden als eigener Eintrag angehängt (gap): Die Kette kennt
            // Orte und Wege, die Zeit dazwischen wäre sonst schlicht weg und die
            // Schritte unzugeordnet. Der Zeitraum bleibt sichtbar.
            // Below MIN_GAP_MS it is only the time between two fixes: its steps go to the
            // entry before, and from a ride on to the next one (moveDriveSteps).
            long dayEndMs = to.getTimeInMillis();
            int k = 0;
            while (k < chainList.size()) {
                long gs = chainList.get(k).getLong("end");
                long ge = (k + 1 < chainList.size()) ? chainList.get(k + 1).getLong("start") : dayEndMs;
                Long attachTo = gapAttach.get(gs);
                if (ge - gs >= 1000 && attachTo != null) {
                    // Zugeordnete Lücke: Schritte und Zeit gehen in den Aufenthalt, kein eigener Eintrag.
                    long s = Math.max(0, stepsBetween(gs, ge, chunks));
                    for (int q = 0; q < chainList.size(); q++) {
                        org.json.JSONObject st = chainList.get(q);
                        if (st.optInt("stop", 0) == 1 && st.optLong("start", -1) == attachTo) {
                            long cur = Math.max(0, st.optLong("steps", 0));
                            st.put("steps", cur + s);
                            // Der Aufenthalt reicht bis zum Ende der zugeordneten Lücke.
                            if (ge > st.optLong("end", 0)) st.put("end", ge);
                            rawSteps.set(q, Math.max(0, rawSteps.get(q)) + s);
                            daySteps += s;
                            break;
                        }
                    }
                    k++;
                    continue;
                }
                if (ge - gs >= 1000) {
                    long s = stepsBetween(gs, ge, chunks);
                    if (s > 0) {
                        // Lücken-Schritte gehören in die zugeordnete Basis (F2): sonst
                        // liegt die Ausgabensumme über dem Health-Connect-Aggregat.
                        daySteps += s;
                        if (ge - gs < MIN_GAP_MS) {
                            long sum = Math.max(0, rawSteps.get(k)) + s;
                            chainList.get(k).put("steps", sum);
                            rawSteps.set(k, sum);
                            k++;
                            continue;
                        }
                        org.json.JSONObject g = new org.json.JSONObject();
                        g.put("stop", 0);
                        // Ein Fix fuer genau diesen Zeitraum hat Vorrang. Ohne ihn bleibt
                        // die Luecke "unknown" — aber sie ist jetzt bearbeitbar.
                        String gapMode = fixedMode(gs, ge);
                        g.put("mode", gapMode == null ? "unknown" : gapMode);
                        g.put("auto", "unknown");
                        if (gapMode != null) g.put("fixed", 1);
                        g.put("start", gs);
                        g.put("end", ge);
                        g.put("dist", 0);
                        g.put("steps", s);
                        g.put("parts", new org.json.JSONArray());
                        g.put("gap", 1);
                        chainList.add(k + 1, g);
                        rawSteps.add(k + 1, s);
                        k += 2;
                        continue;
                    }
                }
                k++;
            }
            long dropped = moveDriveSteps(chainList, rawSteps);
            if (dropped > 0) {
                // Ziellose Fahrten tragen ihre Schritte nirgends mehr (F3): sie
                // entfallen aus der zugeordneten Basis und erscheinen im Rest.
                daySteps -= dropped;
            }
            org.json.JSONArray chainArr = new org.json.JSONArray();
            for (org.json.JSONObject j : chainList) chainArr.put(j);
            // Skalierung: Rohdaten können Doppelzählungen enthalten, deshalb
            // skalieren wir auf die aggregierte (deduplizierte) Gesamtzahl. Verteilt
            // wird auf alle Einträge inklusive der Lücken — die tragen jetzt auch
            // Schritte. Liegt das Aggregat ÜBER der zuordenbaren Summe, wird nicht
            // aufgebläht: der Überschuss ist unzugeordnet und wird als solcher
            // ausgewiesen (N7).
            // Die aggregierte Tagessumme von Health Connect gilt immer für HEUTE.
            // Für einen vergangenen Tag wäre sie falsch (Log 17.12. 15:52: ein alter Tag
            // zeigte 2.816 unzugeordnete Schritte, die zu heute gehörten).
            // Tagessumme aus der eigenen Tabelle: fest je Tag, nachtraeglich nachziehbar.
            double[] hd = db.healthDay(start);
            long agg = hd != null && hd[0] >= 0 ? Math.round(hd[0]) : -1;
            if (isToday(start) && agg < 0) agg = aggFor(start); // solange der erste Abgleich laeuft
            long unassigned = 0;
            if (agg > 0 && daySteps > 0) {
                double scale = (double) agg / (double) daySteps;
                if (scale > 1.0) {
                    unassigned = agg - daySteps;
                    scale = 1.0;
                }
                if (scale < 1.0) {
                    for (int i = 0; i < chainList.size(); i++) {
                        org.json.JSONObject j = chainList.get(i);
                        long raw = rawSteps.get(i);
                        if (raw > 0) j.put("steps", Math.round(raw * scale));
                    }
                }
                daySteps = agg - unassigned;
            } else if (agg > 0) {
                // Kein Ort und kein Fußweg, aber Schritte am Tag: sie gehören keinem
                // Abschnitt und werden als unzugeordnet ausgewiesen statt aufgeblasen.
                unassigned = agg;
            }
            // Protokoll nur bei echter Änderung: die Oberfläche fragt alle vier Sekunden,
            // sonst stehen hunderte identische Zeilen pro Tag im Log und verdrängen die
            // Befunde, für die es da ist.
            String stepsKey = daySteps + "/" + unassigned + "/" + chain.size();
            if (!stepsKey.equals(lastStepsLog)) {
                lastStepsLog = stepsKey;
                Log.w("DAY", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date(from.getTimeInMillis()))
                        + " steps " + daySteps + " (unassigned " + unassigned + ", points "
                        + pts.size() + ") from " + chainArr.length() + " entries");
            }
            o.put("chain", chainArr);
            o.put("stepsUnassigned", unassigned);
            o.put("stepsState", stepsState());

            org.json.JSONObject totals = new org.json.JSONObject();
            totals.put("walk", walk / 1000);
            totals.put("run", run / 1000);
            totals.put("cycle", cycle / 1000);
            totals.put("drive", drive / 1000);
            totals.put("transit", transit / 1000);
            totals.put("still", still / 1000);
            totals.put("unknown", unknown / 1000);
            o.put("totals", totals);
            o.put("corrected", corrected);

            org.json.JSONArray pathArr = new org.json.JSONArray();
            List<Seg.P> line = LineThinner.withoutStrays(Seg.drawable(pts));
            List<String[]> fixes = db.fixes(start, end);
            // The map draws the line up to a point in this point's color.
            int[] color = new int[line.size()];
            for (int i = 0; i < color.length; i++) {
                String gapMode = i == 0 ? null : Seg.gapMode(segs, fixes, line.get(i - 1).ts, line.get(i).ts);
                color[i] = gapMode == null ? modeCode(line.get(i).ts, segs) : modeCode(gapMode);
            }
            for (int i : LineThinner.keep(line, color)) {
                Seg.P p = line.get(i);
                pathArr.put(new org.json.JSONArray().put(round5(p.lat)).put(round5(p.lon)).put(color[i]));
            }
            o.put("path", pathArr);

            // Stations for the map: both ends of every ride shown as transit, each once.
            // A ride corrected to another mode has none; nothing of this is stored.
            org.json.JSONArray stationArr = new org.json.JSONArray();
            java.util.Set<Stations.Place> seen = new java.util.HashSet<>();
            for (Seg.S s : segs) {
                if (!Seg.TRANSIT.equals(s.mode)) continue;
                for (Stations.Hit h : new Stations.Hit[]{s.from, s.to}) {
                    if (h == null || !seen.add(h.place)) continue;
                    stationArr.put(new org.json.JSONArray().put(round5(h.lat)).put(round5(h.lon))
                            .put(h.place.name));
                }
            }
            o.put("stations", stationArr);
            return o.toString();
        } catch (org.json.JSONException je) {
            Log.w("DAY", "json build failed: " + je.getMessage());
            return errorJson(year, month, dayOfMonth, je);
        }
    }

    /**
     * Wendet gespeicherte Handkorrekturen an und liefert je Abschnitt die Art, die die
     * Automatik erkannt hatte — damit die Oberfläche „korrigiert" markieren kann.
     * Eine Korrektur gilt immer für den Abschnitt mit der größten zeitlichen Überdeckung,
     * damit eine gesetzte Art nicht auf Nachbarabschnitte überspringt.
     */

    /**
     * Art, die der Nutzer fuer genau diesen Zeitraum gesetzt hat — oder null.
     *
     * <p>Gebraucht fuer Luecken: Sie entstehen ohne Segment, deshalb kann
     * {@link #applyFixes} sie nicht erreichen. Ohne diese Abfrage nahm die Oberflaeche
     * die Aenderung an, speicherte sie, und die Luecke blieb trotzdem "unknown"
     * (Befund Flo, 21.12.).</p>
     */
    private String fixedMode(long start, long end) {
        try {
            List<String[]> fixes = db.fixes(start, end);
            String best = null;
            long bestOverlap = 0;
            for (String[] f : fixes) {
                long fs = Long.parseLong(f[0]), fe = Long.parseLong(f[1]);
                long lo = Math.max(start, fs), hi = Math.min(end, fe);
                if (hi - lo > bestOverlap) { bestOverlap = hi - lo; best = f[2]; }
            }
            return bestOverlap > 0 ? best : null;
        } catch (Exception e) {
            return null;
        }
    }

    private java.util.Map<Seg.S, String> applyFixes(List<Seg.S> segs, long from, long to) {
        java.util.Map<Seg.S, String> autos = new java.util.HashMap<>();
        for (Seg.S s : segs) autos.put(s, s.mode);
        List<String[]> fixes = db.fixes(from, to);
        for (String[] f : fixes) {
            long fs = Long.parseLong(f[0]), fe = Long.parseLong(f[1]);
            String mode = f[2];
            if (mode == null || mode.isEmpty() || fe <= fs || Seg.marksGap(fs, fe)) continue;
            // Frueher wurde nur EIN Segment umgeschrieben (das mit der groessten
            // Ueberlappung). Lag die Korrektur nur ueber einem Teil eines laengeren
            // Abschnitts, traf sie damit den falschen — im Protokoll sichtbar als
            // "set to drive (automatic said drive)", waehrend die Anzeige weiter
            // "Unclear" zeigte. Jetzt wird der Abschnitt an den Grenzen der Korrektur
            // geteilt: nur das Stueck dazwischen bekommt die neue Art.
            java.util.List<Seg.S> pieces = new java.util.ArrayList<>();
            for (Seg.S s : segs) {
                if (s.end <= fs || s.start >= fe) { pieces.add(s); continue; }   // unberuehrt
                if (s.start >= fs && s.end <= fe) { s.mode = mode; pieces.add(s); continue; } // ganz drin
                // Die Teilstuecke muessen ihre automatische Art behalten, sonst zeigt die
                // Oberflaeche sie als "korrigiert" an, obwohl nur der mittlere Teil es ist.
                String auto = autos.get(s);
                if (s.start < fs) {
                    Seg.S left = cloneSeg(s, s.start, fs, s.mode);
                    autos.put(left, auto);
                    pieces.add(left);
                }
                Seg.S mid = cloneSeg(s, Math.max(s.start, fs), Math.min(s.end, fe), mode);
                autos.put(mid, auto);
                pieces.add(mid);
                if (s.end > fe) {
                    Seg.S right = cloneSeg(s, fe, s.end, s.mode);
                    autos.put(right, auto);
                    pieces.add(right);
                }
            }
            pieces.sort((a, b) -> Long.compare(a.start, b.start));
            segs.clear();
            segs.addAll(pieces);
        }
        return autos;
    }

    /** Kopie eines Abschnitts mit neuen Grenzen; die automatische Art bleibt erhalten. */
    private static Seg.S cloneSeg(Seg.S src, long start, long end, String mode) {
        Seg.S s = new Seg.S();
        s.start = start;
        s.end = end;
        s.mode = mode;
        s.dist = src.dist * ((double) (end - start) / Math.max(1, src.end - src.start));
        s.n = src.n;
        s.line = src.line;
        // A piece cut off by a correction keeps only the station at its own end.
        if (start == src.start) s.from = src.from;
        if (end == src.end) s.to = src.to;
        return s;
    }

    /** 0 stehen, 1 gehen, 2 laufen, 3 Rad, 4 Fahrzeug, 5 unklar, 6 ÖPNV. */
    private static int modeCode(long ts, List<Seg.S> segs) {
        for (Seg.S s : segs) if (ts >= s.start && ts <= s.end) {
            int code = modeCode(s.mode);
            if (code != 5) return code;
        }
        return 5;
    }

    private static int modeCode(String mode) {
        if (Seg.STILL.equals(mode)) return 0;
        if (Seg.WALK.equals(mode)) return 1;
        if (Seg.RUN.equals(mode)) return 2;
        if (Seg.CYCLE.equals(mode)) return 3;
        if (Seg.DRIVE.equals(mode)) return 4;
        if (Seg.TRANSIT.equals(mode)) return 6;
        return 5;
    }

    /** Text für JSON säubern. */
    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c == '\t') b.append("\\t");
            // Jedes andere Steuerzeichen macht aus der Antwort ungültiges JSON — und
            // damit fiel die ganze Tagesansicht früher auf Beispieldaten zurück.
            else if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }

    private static double round5(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return 0;
        return Math.round(v * 100000.0) / 100000.0;
    }
}
