package de.ggvalueinc.thru;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Weckt die App alle zehn Minuten und startet den Aufzeichnungsdienst, wenn er fehlt.
 *
 * <p>Xiaomi beendet Vordergrunddienste trotz erteilter Berechtigungen und trotz
 * abgeschalteter Akku-Optimierung. Ohne diesen Wecker bleibt die Aufzeichnung dann bis zum
 * nächsten Öffnen der App aus — im Protokoll sichtbar als „recording was on, service missing".
 * Der Wecker ist ungenau (setInexactRepeating), kostet also keinen Strom und keine
 * Sonderberechtigung, und prüft nur den eigenen Zustand.</p>
 */
public class KeepAlive extends BroadcastReceiver {

    private static final String ACTION = "de.ggvalueinc.thru.KEEP";
    private static final long EVERY_MS = 10 * 60 * 1000L;

    @Override
    public void onReceive(Context c, Intent intent) {
        Log.init(c);      // der Empfänger läuft in einem frisch gestarteten Prozess
        SharedPreferences p = c.getSharedPreferences("timeline", Context.MODE_PRIVATE);
        boolean wanted = p.getBoolean("running", false);
        if (!wanted) {
            Log.w("KEEP", "check: not recording, nothing to do");
            return;
        }
        long beatAt = p.getLong("beatAt", 0);
        long silent = beatAt == 0 ? -1 : (System.currentTimeMillis() - beatAt) / 1000;
        // Ein laufender Dienst meldet sich jede Minute. Schweigt er seit über drei Minuten,
        // ist er weg oder eingefroren — dann erst wird gestartet.
        if (silent >= 0 && silent < 180) {
            Log.w("KEEP", "check: service alive, last beat " + silent + " s ago");
            return;
        }
        Log.w("KEEP", "check: no beat for " + (silent < 0 ? "ever" : silent + " s") + ", starting it");
        try {
            Intent svc = new Intent(c, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(svc);
            else c.startService(svc);
            Log.w("KEEP", "recording wanted, service asked to run");
        } catch (Throwable t) {
            Log.w("KEEP", "could not start the service: " + t);
        }
    }

    /** Legt den Wecker an; mehrfaches Aufrufen ist harmlos. */
    public static void schedule(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + EVERY_MS, EVERY_MS, pending(c));
            Log.w("KEEP", "watchdog armed, every " + (EVERY_MS / 60000) + " minutes");
        } catch (Throwable t) {
            Log.w("KEEP", "could not arm the watchdog: " + t);
        }
    }

    /** Nimmt den Wecker zurück, wenn die Aufzeichnung absichtlich endet. */
    public static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pending(c));
            Log.w("KEEP", "watchdog disarmed");
        } catch (Throwable t) {
            Log.w("KEEP", "could not disarm the watchdog: " + t);
        }
    }

    private static PendingIntent pending(Context c) {
        Intent i = new Intent(c, KeepAlive.class).setAction(ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, 4711, i, flags);
    }
}
