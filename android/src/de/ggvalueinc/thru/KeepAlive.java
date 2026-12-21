package de.ggvalueinc.thru;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Weckt die App alle zehn Minuten und stößt eine Ortung an, wenn der Dienst zwar läuft,
 * aber seit einer Weile nichts mehr geliefert hat.
 *
 * <p>Zwei Dinge waren hier falsch und erklären die langen Löcher im Protokoll: Der Wecker
 * war ein <i>ungenauer</i> Wecker ({@code setInexactRepeating}), den Android im Stromsparmodus
 * um Minuten bis Stunden verschiebt — und beim Aufwachen wurde nur geprüft, ob der Dienst
 * lebt, nicht ob er noch Ortungen bekommt. Am 18.12. stand deshalb „service alive" im Log,
 * während 103 Minuten lang keine einzige Ortung ankam.</p>
 *
 * <p>Jetzt: {@code setAndAllowWhileIdle} — feuert auch im Stromsparmodus, ohne die
 * Sonderberechtigung für exakte Wecker. Und wenn der letzte Fix zu alt ist, holt
 * {@link TrackService#poke(Context)} mit einem kurzen Wachhalten eine Ortung.</p>
 */
public class KeepAlive extends BroadcastReceiver {

    private static final String ACTION = "de.ggvalueinc.thru.KEEP";
    private static final long EVERY_MS = 10 * 60 * 1000L;
    /** Ab dieser Stille gilt die Ortung als eingeschlafen (der Dienst meldet jede Minute). */
    private static final long STALE_FIX_S = 150;

    @Override
    public void onReceive(Context c, Intent intent) {
        Log.init(c);      // der Empfänger läuft in einem frisch gestarteten Prozess
        // Der Wecker plant sich selbst neu: setAndAllowWhileIdle ist ein Einzelwecker.
        schedule(c);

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
        } else {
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

        // Der Dienst lebt, bekommt aber keine Ortung mehr: Wecken und einmal nachfragen.
        long fixAt = TrackService.lastFixMs;
        long fixAge = fixAt == 0 ? Long.MAX_VALUE : (System.currentTimeMillis() - fixAt) / 1000;
        if (fixAge > STALE_FIX_S) {
            Log.w("KEEP", "fix is " + (fixAge == Long.MAX_VALUE ? "missing" : fixAge + " s old")
                    + ", asking for one");
            TrackService.poke(c);
        }
    }

    /** Legt den Wecker an; mehrfaches Aufrufen ist harmlos. */
    public static void schedule(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long at = System.currentTimeMillis() + EVERY_MS;
            if (Build.VERSION.SDK_INT >= 23) {
                // Feuert auch im Stromsparmodus (Doze). Android drosselt solche Wecker auf
                // etwa einen alle neun Minuten — zehn Minuten Abstand passen dazu.
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(c));
            } else {
                am.set(AlarmManager.RTC_WAKEUP, at, pending(c));
            }
            Log.w("KEEP", "watchdog armed, every " + (EVERY_MS / 60000) + " minutes (idle-safe)");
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
