package de.ggvalueinc.thru;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationRequest;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * Nimmt Ortung und Sensoren auf, solange die Aufzeichnung läuft.
 * Nur Framework-Klassen: kein Fused Location Provider, keine Play-Dienste.
 */
public class TrackService extends Service implements LocationListener, SensorEventListener {

    public static final String CHANNEL = "tracking";
    private static final int NOTIF_ID = 41;

    private static volatile boolean running = false;

    // Zähler für das eingebaute Protokoll und die Diagnose-Anzeige
    public static volatile int fixes = 0, drops = 0, gaps = 0;
    public static volatile long lastFixMs = 0;

    private long lastStoredMs = 0;
    private final FixFilter filter = new FixFilter();
    private long lastFixLogMs = 0;
    /** Letzter guter GPS-Fix (Güte <= 30 m) — Grundlage für die Netzfix-Sperre. */
    private long lastGpsGoodMs = 0;
    private boolean gapOpen = false;
    private long lastBeat = 0;
    /** Beat auf einem eigenen Hintergrund-Thread: Die Oberfläche darf den
     *  Main-Thread blockieren, ohne dass der Wachhund den Dienst für tot hält
     *  und ihn alle zehn Minuten unnötig neu startet (Log 18.12.: „no beat for
     *  188 s“ bei laufendem Dienst). */
    private HandlerThread beatThread;
    private Handler beat;

    private LocationManager lm;
    private SensorManager sm;
    private Db db;

    private final ArrayDeque<Long> stepTimes = new ArrayDeque<>();   // Zeitpunkte einzelner Schritte
    private final ArrayDeque<double[]> accelWindow = new ArrayDeque<>(); // [ts, Betrag]
    /** Drehrate je Achse, damit sich Frequenz und Achsenanteil bestimmen lassen. */
    private final ArrayDeque<double[]> gyroWindow = new ArrayDeque<>();  // [ts, x, y, z]
    /** Beschleunigung je Achse — fuer die seitliche Wackelbewegung des Radfahrens. */
    private final ArrayDeque<double[]> accelAxis = new ArrayDeque<>();   // [ts, x, y, z]

    private long lastStepMs = 0;
    /** Solange steht, pausiert das Profil „sparsam" GPS und lässt nur Netz laufen. */
    private boolean gpsPaused = false;
    /** Letzte echte Bewegung; Grundlage für die Pause im Sparprofil. */
    private long lastMoveMs = 0;
    /** Letzte Taktzeile im Protokoll. */
    private long lastBeatLogMs = 0;

    public static boolean isRunning() { return running; }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.init(this);
        RawLog.init(this);
        Crash.install(this);
        Log.w("SVC", "created, android " + Build.VERSION.RELEASE + " (api " + Build.VERSION.SDK_INT + ")");
        db = new Db(this);
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        // Beat auf eigenem Thread, damit eine blockierte Oberfläche den
        // Lebenszeichen-Stand nicht stehen lässt (siehe Feld-Kommentar).
        beatThread = new HandlerThread("thru-beat", Process.THREAD_PRIORITY_BACKGROUND);
        beatThread.start();
        beat = new Handler(beatThread.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Ein Weckruf fragt nur nach einer Ortung und laesst den Dienst sonst in Ruhe.
        if (intent != null && "poke".equals(intent.getAction())) {
            Log.w("WAKE", "poke received");
            askOnce();
        }
        if (intent != null && "de.ggvalueinc.thru.STOP".equals(intent.getAction())) {
            Log.w("SVC", "stop requested by user");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && "de.ggvalueinc.thru.PROFILE".equals(intent.getAction()) && running) {
            Log.w("PROFILE", "changed to " + profile() + ", re-registering");
            register();
            startBeat();
            return START_STICKY;
        }
        // Erst der Vordergrund, dann die Frage, ob schon läuft: startForegroundService
        // verlangt, dass startForeground in jedem Fall folgt, sonst beendet Android den
        // Dienst mit einer Ausnahme.
        try {
            // Ab Android 14 muss der Typ mitgegeben werden. Ohne ihn wirft das System
            // eine SecurityException, sobald der Dienst aus dem Hintergrund startet
            // (Log 17.12. 17:18: „Starting FGS with type location callerApp=…"), und die
            // Aufzeichnung bleibt tot, obwohl sie gewünscht ist.
            if (Build.VERSION.SDK_INT >= 34) {
                // Ab Android 14 ist der Typ Pflicht, sonst verweigert das System den
                // Start aus dem Hintergrund mit einer SecurityException.
                startForeground(NOTIF_ID, buildNotification(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                // Vor 34 gibt es den Typ zwar ab 29, er ist aber nicht nötig; ihn zu
                // erzwingen hat den Dienst auf dem Testgerät lahmgelegt.
                startForeground(NOTIF_ID, buildNotification());
            }
        } catch (Throwable t) {
            Log.w("SVC", "startForeground failed: " + t);
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < Math.min(4, st.length); i++) Log.w("SVC", "  at " + st[i]);
            // Der Wunsch bleibt gesetzt: der nächste Start (auch per Watchdog) versucht
            // es erneut, statt dass die Aufzeichnung stillschweigend aus ist.
            stopSelf();
            return START_NOT_STICKY;
        }
        // Mehrfache Startaufrufe sind harmlos, aber sie würden die Ortung jedes Mal neu
        // anfordern und damit doppelte Fixes erzeugen. Ein laufender Dienst bleibt wie er ist.
        if (running) {
            // Laeuft schon: Beat trotzdem neu aufziehen. Genau hier sass der Fehler,
            // der im Log als "no beat for 200 s" auftauchte — der Waechter konnte
            // einen veralteten Beat nicht reparieren, weil dieser Zweig frueh zurueckging.
            Log.w("SVC", "start ignored, service already running, beat re-armed");
            startBeat();
            return START_STICKY;
        }
        Log.w("SVC", "started (fresh)");
        prefs().edit().putBoolean("running", true).commit();
        running = true;
        KeepAlive.schedule(this);
        register();
        startBeat();
        return START_STICKY;
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("timeline", MODE_PRIVATE);
    }

    private void register() {
        // Doppelte Ortungsanfragen beim selben Anbieter liefern denselben Fix zweimal;
        // deshalb fliegt eine alte Anmeldung raus, bevor neu angefragt wird.
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        gpsPaused = false;
        boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        Log.w("PERM", "fine=" + fine + " coarse=" + coarse
                + " background=" + (Build.VERSION.SDK_INT < 29 || checkSelfPermission(
                        Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)
                + " notif=" + (Build.VERSION.SDK_INT < 33 || checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED));
        if (!fine && !coarse) {
            Log.w("PERM", "no location permission at all, nothing will be recorded");
        }

        // Profile: sparsam nimmt nur Netz, solange man steht; normal mischt beides;
        // genau fragt GPS eng und ignoriert das Sparen (Feature 7 der Sammelliste).
        Log.w("PROFILE", "active profile: " + profile());
        if (!P_SPAR.equals(profile())) ask(LocationManager.GPS_PROVIDER);
        ask(LocationManager.NETWORK_PROVIDER);
        ask(LocationManager.PASSIVE_PROVIDER);

        for (String p : lm.getProviders(true)) {
            try {
                Log.w("PROV", p + " enabled=" + lm.isProviderEnabled(p)
                        + " lastFixAge=" + (lm.getLastKnownLocation(p) == null ? "none"
                        : (System.currentTimeMillis() - lm.getLastKnownLocation(p).getTime()) / 1000 + "s"));
            } catch (Exception ignored) { }
        }

        Sensor step = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        if (step != null) sm.registerListener(this, step, SensorManager.SENSOR_DELAY_NORMAL);
        else Log.w("SENS", "no step detector on this device");
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc != null) sm.registerListener(this, acc,
                P_SPAR.equals(profile()) ? SensorManager.SENSOR_DELAY_NORMAL : SensorManager.SENSOR_DELAY_UI);
        else Log.w("SENS", "no accelerometer on this device");
        // Das Gyroskop ist das Merkmal, das Rad von Fahrzeug trennt: Trittfrequenz
        // pendelt mit 1 bis 1,7 Hz um die Laengsachse, eine Kurvenfahrt im Auto bleibt
        // unter 0,5 Hz. Ohne diesen Sensor ist die Unterscheidung nicht moeglich.
        Sensor gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro != null) sm.registerListener(this, gyro,
                P_SPAR.equals(profile()) ? SensorManager.SENSOR_DELAY_NORMAL : SensorManager.SENSOR_DELAY_UI);
        else Log.w("SENS", "no gyroscope on this device — Rad und Fahrzeug bleiben unsicher");
    }

    /** Aktives Aufnahmeprofil: sparsam, normal oder genau. */
    public static final String P_SPAR = "sparsam";
    public static final String P_NORMAL = "normal";
    public static final String P_GENAU = "genau";

    static String profileOf(SharedPreferences p) {
        String s = p.getString("profile", P_NORMAL);
        return P_SPAR.equals(s) || P_GENAU.equals(s) ? s : P_NORMAL;
    }

    private String profile() { return profileOf(prefs()); }

    /** Wechselt das Profil und stellt die Ortung sofort neu ein. */
    public static void setProfile(Context ctx, String name) {
        String p = P_SPAR.equals(name) || P_GENAU.equals(name) ? name : P_NORMAL;
        ctx.getSharedPreferences("timeline", MODE_PRIVATE).edit().putString("profile", p).apply();
        if (running) {
            Intent i = new Intent(ctx, TrackService.class);
            i.setAction("de.ggvalueinc.thru.PROFILE");
            ctx.startService(i);
        }
    }

    /** Fordert Ortung für einen Anbieter an und protokolliert, was daraus wird. */
    private void ask(String provider) {
        try {
            if (lm.getProvider(provider) == null) {
                Log.w("PROV", provider + " not present");
                return;
            }
            String prof = profile();
            if (Build.VERSION.SDK_INT >= 31) {
                // Ab Android 31 nimmt das System eine LocationRequest entgegen; die alte
                // Variante mit Millisekunden wird im Hintergrund gedrosselt. Die Güte
                // muss zum Anbieter passen: GPS darf hochgenau, Netz nur grob.
                boolean gps = LocationManager.GPS_PROVIDER.equals(provider);
                long interval, minInt, minDist, maxDelay;
                boolean high;
                if (P_GENAU.equals(prof)) {
                    interval = gps ? 2000 : 30000;
                    minInt = gps ? 1000 : 15000;
                    minDist = gps ? 2 : 25;
                    maxDelay = gps ? 6000 : 60000;
                    high = gps;
                } else if (P_SPAR.equals(prof)) {
                    interval = gps ? 60000 : 300000;
                    minInt = gps ? 30000 : 120000;
                    minDist = gps ? 50 : 150;
                    maxDelay = gps ? 180000 : 600000;
                    high = false;
                } else {
                    interval = gps ? 5000 : 60000;
                    minInt = gps ? 3000 : 30000;
                    minDist = gps ? 5 : 50;
                    maxDelay = gps ? 15000 : 120000;
                    high = gps;
                }
                LocationRequest req = new LocationRequest.Builder(interval)
                        .setMinUpdateIntervalMillis(minInt)
                        .setMinUpdateDistanceMeters(minDist)
                        .setMaxUpdateDelayMillis(maxDelay)
                        .setQuality(high ? LocationRequest.QUALITY_HIGH_ACCURACY
                                        : LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
                        .build();
                lm.requestLocationUpdates(provider, req, getMainExecutor(), this);
                Log.w("PROV", provider + " requested (" + prof + ", " + (interval / 1000) + " s / "
                        + Math.round(minDist) + " m / " + (high ? "high" : "balanced") + ")");
            } else {
                long ms = P_GENAU.equals(prof) ? 2000 : P_SPAR.equals(prof) ? 60000 : 3000;
                float m = P_GENAU.equals(prof) ? 2f : P_SPAR.equals(prof) ? 50f : 5f;
                lm.requestLocationUpdates(provider, ms, m, this);
                Log.w("PROV", provider + " requested (" + prof + ", legacy " + (ms / 1000) + " s)");
            }
        } catch (SecurityException e) {
            Log.w("PROV", provider + " refused: " + e.getMessage());
        } catch (Exception e) {
            Log.w("PROV", provider + " failed: " + e);
        }
    }

    /** Alle 60 s ein Lebenszeichen, damit auch Funkstille erkennbar ist. */
    private void startBeat() {
        beat.removeCallbacksAndMessages(null);
        beat.postDelayed(new Runnable() {
            public void run() {
                if (!running) return;
                // Lebenszeichen für den Wachhund: er startet den Dienst nur neu, wenn dieses
                // Zeichen zu alt ist. Sonst würde er ihn im Zehn-Minuten-Takt erfolglos anstoßen.
                prefs().edit().putLong("beatAt", System.currentTimeMillis()).apply();
                long age = lastFixMs == 0 ? -1 : (System.currentTimeMillis() - lastFixMs) / 1000;
                // Taktzeile nur alle zehn Minuten: der Beat läuft jede Minute, im Log
                // standen sonst über 600 identische Zeilen pro Tag und verdrängten die
                // Ausnahmen (Log 16./17.12.).
                if (System.currentTimeMillis() - lastBeatLogMs > 600000) {
                    lastBeatLogMs = System.currentTimeMillis();
                    Log.w("BEAT", "fixes=" + fixes + " drops=" + drops + " gaps=" + gaps
                            + " lastFixAge=" + (age < 0 ? "none" : age + "s")
                            + " points=" + db.count());
                }
                // Eine Lücke wird notiert, wenn sie beginnt. Sonst sieht man im Protokoll
                // nur, dass irgendwann wieder etwas kam, aber nicht, seit wann es fehlt.
                if (age > 300 && !gapOpen) {
                    gapOpen = true;
                    Log.w("GAP", "no accepted fix for " + age + " s (open)");
                }
                // Sparprofil: steht man länger als zehn Minuten, wird GPS abgemeldet
                // und nur der Netzdienst bleibt — das spart den größten Akkuanteil,
                // ohne den Tag zu verlieren. Bewegung holt GPS zurück (Feature 7).
                if (P_SPAR.equals(profile())) {
                    boolean still = lastMoveMs > 0
                            && System.currentTimeMillis() - lastMoveMs > 10 * 60000L;
                    if (still && !gpsPaused) {
                        try { lm.removeUpdates(TrackService.this); } catch (Exception ignored) { }
                        ask(LocationManager.NETWORK_PROVIDER);
                        ask(LocationManager.PASSIVE_PROVIDER);
                        gpsPaused = true;
                        Log.w("PROFILE", "still for 10 min, GPS paused (network only)");
                    } else if (!still && gpsPaused) {
                        ask(LocationManager.GPS_PROVIDER);
                        gpsPaused = false;
                        Log.w("PROFILE", "movement again, GPS resumed");
                    }
                } else if (gpsPaused) {
                    ask(LocationManager.GPS_PROVIDER);
                    gpsPaused = false;
                }
                beat.postDelayed(this, 60000);
            }
        }, 60000);
    }

    private void unregister() {
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        sm.unregisterListener(this);
    }

    // ---- Aufwachen aus dem Stromsparmodus -----------------------------------

    /** Hält die CPU kurz wach, damit eine angeforderte Ortung auch ankommt. */
    private static volatile PowerManager.WakeLock pokeLock;

    /**
     * Weckt die Ortung, wenn der Dienst zwar läuft, aber seit Minuten nichts geliefert hat.
     *
     * <p>Wird vom Wecker ({@link KeepAlive}) aufgerufen. Im Stromsparmodus schläft die CPU,
     * und ein Ortungsauftrag liegt dann einfach da, ohne dass etwas passiert — im Protokoll
     * vom 18.12. waren das 103 Minuten am Stück. Deshalb: CPU für 90 Sekunden wachhalten und
     * einmal gezielt nach einer Ortung fragen. Danach wird die Sperre wieder freigegeben,
     * damit der Akku nicht leidet.</p>
     */
    public static void poke(Context c) {
        try {
            Context app = c.getApplicationContext();
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && (pokeLock == null || !pokeLock.isHeld())) {
                pokeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "thru:poke");
                pokeLock.acquire(90_000L);
                Log.w("WAKE", "cpu held for 90 s to get one fix");
            }
            Intent svc = new Intent(app, TrackService.class).setAction("poke");
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(svc);
            else app.startService(svc);
        } catch (Throwable t) {
            Log.w("WAKE", "could not poke: " + t);
        }
    }

    /** Fragt jeden vorhandenen Anbieter einmal nach der aktuellen Position. */
    private void askOnce() {
        boolean asked = false;
        try {
            if (lm == null) return;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (lm.getProvider(p) == null || !lm.isProviderEnabled(p)) continue;
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        lm.getCurrentLocation(p, null, getMainExecutor(), loc -> {
                            if (loc != null) onLocationChanged(loc);
                        });
                    } else {
                        lm.requestSingleUpdate(p, this, Looper.getMainLooper());
                    }
                    asked = true;
                } catch (SecurityException se) {
                    Log.w("WAKE", p + " refused: " + se.getMessage());
                }
            }
            Log.w("WAKE", asked ? "asked for one fix" : "no provider available for a single fix");
        } catch (Throwable t) {
            Log.w("WAKE", "single fix failed: " + t);
        }
    }

    @Override
    public void onDestroy() {
        Log.w("SVC", "destroyed after " + fixes + " fixes, " + drops + " dropped, " + gaps + " gaps");
        beat.removeCallbacksAndMessages(null);
        if (beatThread != null) beatThread.quitSafely();
        running = false;
        prefs().edit().putBoolean("running", false).apply();
        KeepAlive.cancel(this);
        unregister();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /** Wird gerufen, wenn die App aus der Übersicht gewischt wird. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Log.w("SVC", "task removed from recents, recording=" + prefs().getBoolean("running", false));
        super.onTaskRemoved(rootIntent);
    }

    // ---- Ortung -------------------------------------------------------------

    @Override
    public void onLocationChanged(Location loc) {
        long ts = loc.getTime() == 0 ? System.currentTimeMillis() : loc.getTime();
        double spd = loc.hasSpeed() ? loc.getSpeed() : 0;
        double alt = loc.hasAltitude() ? loc.getAltitude() : Double.NaN;
        String prov = loc.getProvider();
        if (!loc.hasAccuracy()) {
            drops++;
            RawLog.drop(ts, loc.getLatitude(), loc.getLongitude(), Double.NaN, spd, prov, alt, "no_accuracy",
                cadence(ts), motion(), sats(loc), battPct(), charging());
            Log.w("DROP", "no accuracy, " + prov);
            return;
        }
        // Netzfix-Sperre (14.12.): solange GPS mit guter Güte liefert, wird kein
        // grober Netzfunk dazwischen gespeichert. Sonst zieht ein 100-m-Punkt die
        // Route zwischen zwei 4-m-Fixen zur Seite.
        boolean isGps = android.location.LocationManager.GPS_PROVIDER.equals(loc.getProvider());
        boolean isNet = android.location.LocationManager.NETWORK_PROVIDER.equals(loc.getProvider());
        if (isGps && loc.getAccuracy() <= 30) {
            lastGpsGoodMs = ts;
        } else if (isNet && lastGpsGoodMs > 0 && ts - lastGpsGoodMs < 60000
                && loc.getAccuracy() > 40) {
            drops++;
            RawLog.drop(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(), spd, prov, alt, "network_blocked",
                cadence(ts), motion(), sats(loc), battPct(), charging());
            Log.w("DROP", "network " + Math.round(loc.getAccuracy()) + " m, GPS war "
                    + ((ts - lastGpsGoodMs) / 1000) + " s alt und besser");
            return;
        }
        // Güte-Grenze wandert mit der Wartezeit: solange feine Punkte kommen, bleibt sie
        // streng; nach Minuten ohne Punkt wird auch ein grober Fix genommen, sonst
        // entstehen Löcher, in denen drinnen gar nichts mehr gespeichert wird.
        long sinceStore = lastStoredMs == 0 ? Long.MAX_VALUE : ts - lastStoredMs;
        // Grenze bewusst großzügig: drinnen liefert das Gerät fast nur Fixes zwischen
        // 90 und 250 m (Log 16.12.), und mit dem engen 120-m-Limit entstanden Löcher
        // von über einer halben Stunde. Grobe Punkte tragen den Aufenthalt (Stays),
        // aus Strecke und Tempo fliegen sie dort ohnehin heraus.
        double limit = 250;
        if (sinceStore > 420000) limit = 500;
        else if (sinceStore > 180000) limit = 350;
        if (loc.getAccuracy() > limit) {
            drops++;
            RawLog.drop(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(), spd, prov, alt, "over_limit",
                cadence(ts), motion(), sats(loc), battPct(), charging());
            Log.w("DROP", "accuracy " + Math.round(loc.getAccuracy()) + " m, " + loc.getProvider()
                    + " (limit " + Math.round(limit) + ")");
            return;
        }
        if (lastStoredMs > 0 && ts - lastStoredMs > 120000) {
            gaps++;
            Log.w("GAP", "no fix for " + ((ts - lastStoredMs) / 1000) + " s, next fix from " + loc.getProvider());
        }
        // Stillstandsfilter: Rauschen um den letzten Ort wird nicht zur Strecke.
        int verdict = filter.offer(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(),
                spd, cadence(ts), motion(), isGps);
        if (verdict == FixFilter.REJECT) {
            drops++;
            RawLog.drop(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(), spd, prov, alt, "filter_reject",
                cadence(ts), motion(), sats(loc), battPct(), charging());
            Log.w("DROP", "coarse " + loc.getProvider() + " " + Math.round(loc.getAccuracy())
                    + " m, off the last position without movement");
            return;
        }
        lastStoredMs = ts;
        lastFixMs = System.currentTimeMillis();
        gapOpen = false;
        fixes++;
        if (verdict == FixFilter.STORE) {
            store(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(), spd);
            RawLog.fix(ts, loc.getLatitude(), loc.getLongitude(), loc.getAccuracy(), spd, prov, alt, "store",
                cadence(ts), motion(), sats(loc), battPct(), charging());
        } else if (verdict == FixFilter.HEARTBEAT) {
            store(ts, filter.lat(), filter.lon(), filter.acc(), 0);
            RawLog.fix(ts, filter.lat(), filter.lon(), filter.acc(), 0, prov, alt, "heartbeat",
                cadence(ts), motion(), sats(loc), battPct(), charging());
        }
        // Bewegung merken: Grundlage für die GPS-Pause im Sparprofil.
        if (spd > 0.7 || motion() > 0.45 || cadence(ts) >= 55) lastMoveMs = System.currentTimeMillis();
        // Einzelfix nur alle 15 s protokollieren, sonst läuft das Protokoll voll
        if (System.currentTimeMillis() - lastFixLogMs > 15000) {
            lastFixLogMs = System.currentTimeMillis();
            Log.w("FIX", loc.getProvider() + " acc=" + Math.round(loc.getAccuracy())
                    + " spd=" + Math.round(spd * 10) / 10.0
                    + " cad=" + cadence(ts) + " mot=" + Math.round(motion() * 100) / 100.0
                    + " gyr=" + round3(gyroFeatures()[0]) + " gfr=" + round3(gyroFeatures()[1])
                    + " gax=" + round3(gyroFeatures()[2]) + " afr=" + round3(accelFrequency()));
        }
    }

    @Override public void onProviderEnabled(String provider) { Log.w("PROV", provider + " now enabled"); }
    @Override public void onProviderDisabled(String provider) { Log.w("PROV", provider + " now disabled"); }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    private void store(long ts, double lat, double lon, double acc, double spd) {
        double[] gf = gyroFeatures();
        db.insert(ts, lat, lon, acc, spd, cadence(ts), motion(),
                round3(gf[0]), round3(gf[1]), round3(gf[2]), round3(accelFrequency()));
    }

    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }

    // ---- Kontext der Erhebung (Akku, Satelliten) -------------------------

    /** Satellitenzahl des Fix, wie sie der LocationManager meldet; -1 = unbekannt. */
    private static int sats(android.location.Location loc) {
        if (loc == null || loc.getExtras() == null) return -1;
        return loc.getExtras().getInt("satellites", -1);
    }

    /** Akkustand in Prozent aus dem sticky Akku-Intent; -1 = unbekannt. */
    private int battPct() {
        try {
            android.content.Intent i = registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return -1;
            int level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return -1;
            return (int) Math.round(100.0 * level / scale);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Laedt das Geraet gerade (Netzteil oder USB). */
    private boolean charging() {
        try {
            android.content.Intent i = registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return false;
            return i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- Sensoren -----------------------------------------------------------

    @Override
    public void onSensorChanged(SensorEvent e) {
        long now = System.currentTimeMillis();
        if (e.sensor.getType() == Sensor.TYPE_STEP_DETECTOR) {
            lastStepMs = now;
            stepTimes.addLast(now);
            trim(now);
        } else if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            double x = e.values[0], y = e.values[1], z = e.values[2];
            double mag = Math.sqrt(x * x + y * y + z * z);
            accelWindow.addLast(new double[]{now, mag});
            while (!accelWindow.isEmpty() && now - accelWindow.peekFirst()[0] > 2000)
                accelWindow.removeFirst();
            accelAxis.addLast(new double[]{now, x, y, z});
            while (!accelAxis.isEmpty() && now - accelAxis.peekFirst()[0] > 8000)
                accelAxis.removeFirst();
        } else if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            gyroWindow.addLast(new double[]{now, e.values[0], e.values[1], e.values[2]});
            while (!gyroWindow.isEmpty() && now - gyroWindow.peekFirst()[0] > 8000)
                gyroWindow.removeFirst();
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    private void trim(long now) {
        while (!stepTimes.isEmpty() && now - stepTimes.peekFirst() > 90000)
            stepTimes.removeFirst();
    }

    /** Schritte pro Minute im letzten 60-Sekunden-Fenster. */
    private int cadence(long now) {
        trim(now);
        int n = 0;
        for (Iterator<Long> it = stepTimes.descendingIterator(); it.hasNext(); ) {
            if (now - it.next() <= 60000) n++; else break;
        }
        return n;
    }

    /** Streuung der Beschleunigung im letzten Fenster: 0 ruhig, > 1 lebhaft. */
    private double motion() {
        int n = accelWindow.size();
        if (n < 8) return 0;
        double sum = 0;
        for (double[] v : accelWindow) sum += v[1];
        double mean = sum / n;
        double sq = 0;
        for (double[] v : accelWindow) { double d = v[1] - mean; sq += d * d; }
        return Math.sqrt(sq / n);
    }


    // ---- Bewegungsmerkmale fuer den Profilvergleich -------------------------
    //
    // Statt einer einzelnen Wackelzahl werden Frequenz und Achsenanteil bestimmt.
    // Die Frequenz kommt aus den Nulldurchgaengen des mittelwertfreien Signals; das
    // ist billiger als eine Fourier-Transformation und fuer ein einzelnes Merkmal
    // genau genug. Ein Achsenanteil nahe 1 heisst: die Drehung laeuft um eine Achse
    // (Radfahren pendelt um die Laengsachse), ein niedriger Anteil heisst: es dreht
    // unregelmaessig in alle Richtungen (Gehen, Kurvenfahrt).

    private double[] gyroFeatures() {
        if (gyroWindow.size() < 16) return new double[]{0, 0, 0};
        int n = gyroWindow.size();
        double[] sx = new double[n], sy = new double[n], sz = new double[n];
        long t0 = 0, t1 = 0;
        int i = 0;
        for (double[] v : gyroWindow) {
            if (i == 0) t0 = (long) v[0];
            t1 = (long) v[0];
            sx[i] = v[1]; sy[i] = v[2]; sz[i] = v[3];
            i++;
        }
        double mx = mean(sx), my = mean(sy), mz = mean(sz);
        double vx = variance(sx, mx), vy = variance(sy, my), vz = variance(sz, mz);
        double sum = vx + vy + vz;
        double var = Math.sqrt(sum / 3.0);
        double axis = sum <= 1e-9 ? 0 : Math.max(vx, Math.max(vy, vz)) / sum;
        // Nulldurchgaenge auf der stärksten Achse: zwei Durchgaenge ergeben eine Periode.
        double[] dom = (vx >= vy && vx >= vz) ? sx : (vy >= vz ? sy : sz);
        double m = (dom == sx) ? mx : (dom == sy ? my : mz);
        double rms = Math.sqrt((dom == sx ? vx : (dom == sy ? vy : vz)));
        int cross = 0;
        boolean above = false;
        for (int k = 0; k < dom.length; k++) {
            boolean now = (dom[k] - m) > 0;
            if (k > 0 && now != above) cross++;
            above = now;
        }
        double secs = Math.max(0.001, (t1 - t0) / 1000.0);
        double hz = (cross / 2.0) / secs;
        // Bei fast stehendem Gerät ist die Frequenz Rauschen, nicht Rhythmus.
        if (rms < 0.02) hz = 0;
        return new double[]{var, hz, axis};
    }

    private double accelFrequency() {
        if (accelAxis.size() < 16) return 0;
        int n = accelAxis.size();
        double[] mag = new double[n];
        long t0 = 0, t1 = 0;
        int i = 0;
        for (double[] v : accelAxis) {
            if (i == 0) t0 = (long) v[0];
            t1 = (long) v[0];
            mag[i++] = Math.sqrt(v[1] * v[1] + v[2] * v[2] + v[3] * v[3]);
        }
        double m = mean(mag);
        double rms = Math.sqrt(variance(mag, m));
        if (rms < 0.08) return 0;   // kaum Bewegung: keine sinnvolle Frequenz
        int cross = 0;
        boolean above = false;
        for (int k = 0; k < mag.length; k++) {
            boolean now = (mag[k] - m) > 0;
            if (k > 0 && now != above) cross++;
            above = now;
        }
        double secs = Math.max(0.001, (t1 - t0) / 1000.0);
        return (cross / 2.0) / secs;
    }

    private static double mean(double[] a) {
        double s = 0;
        for (double v : a) s += v;
        return a.length == 0 ? 0 : s / a.length;
    }

    private static double variance(double[] a, double m) {
        double s = 0;
        for (double v : a) { double d = v - m; s += d * d; }
        return a.length == 0 ? 0 : s / a.length;
    }

    // ---- Benachrichtigung ---------------------------------------------------

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, TrackService.class);
        stop.setAction("de.ggvalueinc.thru.STOP");
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("Recording your day")
                .setContentText("Location stays on this phone.")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi).build())
                .build();
    }
}
