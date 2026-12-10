package de.flo.timeline;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectManager;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.StepsRecord;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.OutcomeReceiver;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Schritte aus Health Connect. Health Connect ist der Sammelpunkt des Systems: dort
 * liegen die Schritte, die das Telefon selbst und andere Apps gezählt haben. Es ist
 * Google-Code, bleibt aber vollständig auf dem Gerät.
 *
 * Ab Android 14 gehört der Dienst zum System, eine zusätzliche Bibliothek braucht es
 * deshalb nicht. Auf älteren Geräten meldet die App schlicht "nicht verfügbar".
 */
public class Health {

    /** Berechtigung, die der Nutzer einmalig erteilen muss. */
    public static final String PERM = "android.permission.health.READ_STEPS";

    /** Paketname der Health-Connect-App; ohne sie gibt es keine Freigabeseite. */
    static final String HC_PACKAGE = "com.google.android.apps.healthdata";

    /** Ein Stück Schrittzählung des Systems. */
    public static class Chunk {
        public long start, end, count;
        Chunk(long s, long e, long c) { start = s; end = e; count = c; }
    }

    public interface Callback {
        void done(List<Chunk> chunks, String error);
    }

    private static final Executor EXEC = new Executor() {
        public void execute(Runnable r) { new Thread(r, "hc-read").start(); }
    };

    /** Ist der Dienst überhaupt da? */
    public static boolean available(Context ctx) {
        if (Build.VERSION.SDK_INT < 34) return false;
        try {
            return ctx.getSystemService(Context.HEALTHCONNECT_SERVICE) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Darf die App die Schritte lesen? */
    public static boolean granted(Context ctx) {
        if (Build.VERSION.SDK_INT < 34) return false;
        try {
            return ctx.checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** "ok", "denied", "missing" oder "unavailable" — für die Anzeige. */
    public static String state(Context ctx) {
        if (!available(ctx)) return "unavailable";
        if (!appInstalled(ctx)) return "missing";
        return granted(ctx) ? "ok" : "denied";
    }

    /** Ist die Health-Connect-App (die Freigabeseite) auf dem Gerät? */
    public static boolean appInstalled(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(HC_PACKAGE, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Öffnet die Freigabe für die Schritte. */
    public static void request(Activity act) {
        act.runOnUiThread(new Runnable() {
            public void run() {
                // Ab Android 14 ist die Health-Connect-Berechtigung eine ganz normale
                // Laufzeitberechtigung; das System zeigt den Freigabedialog selbst.
                // Die Intent-Wege unten gelten nur für ältere Geräte mit Health-Connect-App.
                if (Build.VERSION.SDK_INT >= 34) {
                    try {
                        act.requestPermissions(new String[]{PERM}, 7);
                        Log.w("HC", "system permission dialog requested");
                        return;
                    } catch (Throwable t) {
                        Log.w("HC", "system dialog failed: " + t);
                    }
                }
                // Ohne die Health-Connect-App gibt es keine Seite, die man öffnen könnte;
                // dann führt der Weg über den Store, damit der Nutzer sie nachinstalliert.
                if (!appInstalled(act)) {
                    Log.w("HC", "health connect app missing, opening store");
                    if (!openStore(act)) Log.w("HC", "no store and no browser either");
                    return;
                }
                if (openPermissions(act)) return;
                if (openHome(act)) return;
                Log.w("HC", "health connect has no permission page on this build");
            }
        });
    }

    /** Die eigentliche Freigabeseite, erst gezielt auf die Health-Connect-App. */
    private static boolean openPermissions(Activity act) {
        try {
            Intent i = new Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS);
            i.setPackage(HC_PACKAGE);
            i.putExtra(Intent.EXTRA_PACKAGE_NAME, act.getPackageName());
            i.addCategory(HealthConnectManager.CATEGORY_HEALTH_PERMISSIONS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            Log.w("HC", "permission page opened");
            return true;
        } catch (Throwable t) {
            Log.w("HC", "permission page failed: " + t);
        }
        try {
            Intent i = new Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS);
            i.putExtra(Intent.EXTRA_PACKAGE_NAME, act.getPackageName());
            i.addCategory(HealthConnectManager.CATEGORY_HEALTH_PERMISSIONS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            Log.w("HC", "permission page opened (unscoped)");
            return true;
        } catch (Throwable t) {
            Log.w("HC", "permission page failed (unscoped): " + t);
        }
        return false;
    }

    /** Notnagel: die allgemeine Health-Connect-Übersicht. */
    private static boolean openHome(Activity act) {
        try {
            Intent i = new Intent("android.health.connect.action.HEALTH_HOME_SETTINGS");
            i.setPackage(HC_PACKAGE);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            Log.w("HC", "home settings opened");
            return true;
        } catch (Throwable t) {
            Log.w("HC", "home settings failed: " + t);
            return false;
        }
    }

    /** Store-Seite der Health-Connect-App, mit Browser als zweitem Weg. */
    private static boolean openStore(Activity act) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("market://details?id=" + HC_PACKAGE));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            Log.w("HC", "store opened");
            return true;
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                        "https://play.google.com/store/apps/details?id=" + HC_PACKAGE));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(i);
                Log.w("HC", "store opened in browser");
                return true;
            } catch (Throwable t2) {
                return false;
            }
        }
    }

    /** Liest die Schritte eines Zeitraums. Antwort kommt auf dem Hauptthread. */
    public static void read(final Context ctx, final long from, final long to, final Callback cb) {
        if (!available(ctx)) { cb.done(null, "unavailable"); return; }
        if (!granted(ctx)) { cb.done(null, "denied"); return; }
        final Handler ui = new Handler(Looper.getMainLooper());
        try {
            HealthConnectManager mgr =
                    (HealthConnectManager) ctx.getSystemService(Context.HEALTHCONNECT_SERVICE);
            if (mgr == null) { cb.done(null, "unavailable"); return; }

            ReadRecordsRequestUsingFilters<StepsRecord> req =
                    new ReadRecordsRequestUsingFilters.Builder<>(StepsRecord.class)
                            .setTimeRangeFilter(new TimeInstantRangeFilter.Builder()
                                    .setStartTime(Instant.ofEpochMilli(from))
                                    .setEndTime(Instant.ofEpochMilli(to))
                                    .build())
                            .setAscending(true)
                            .setPageSize(5000)
                            .build();

            mgr.readRecords(req, EXEC, new OutcomeReceiver<ReadRecordsResponse<StepsRecord>, android.health.connect.HealthConnectException>() {
                @Override
                public void onResult(ReadRecordsResponse<StepsRecord> res) {
                    List<Chunk> out = new ArrayList<>();
                    long sum = 0;
                    List<StepsRecord> recs = res.getRecords();
                    for (StepsRecord r : recs) {
                        long s = r.getStartTime().toEpochMilli();
                        long e = r.getEndTime().toEpochMilli();
                        long c = r.getCount();
                        if (e <= s || c <= 0) continue;
                        out.add(new Chunk(s, e, c));
                        sum += c;
                    }
                    Log.w("HC", "steps read: " + out.size() + " records, " + sum + " steps"
                            + (res.getNextPageToken() != 0 ? " (truncated)" : ""));
                    final List<Chunk> fin = out;
                    ui.post(new Runnable() { public void run() { cb.done(fin, null); } });
                }

                @Override
                public void onError(android.health.connect.HealthConnectException e) {
                    Log.w("HC", "read failed: code " + e.getErrorCode() + " " + e.getMessage());
                    final String msg = "error " + e.getErrorCode();
                    ui.post(new Runnable() { public void run() { cb.done(null, msg); } });
                }
            });
        } catch (Throwable t) {
            Log.w("HC", "read threw: " + t);
            cb.done(null, "error " + t.getClass().getSimpleName());
        }
    }

    /**
     * Verteilt die Schritte eines Zeitraums auf eine Liste von Zeitfenstern.
     * Jeder Eintrag zählt nur den Anteil, der in sein Fenster fällt — sonst
     * bekäme ein fünfminütiger Halt die Schritte einer Stunde.
     */
    public static long share(List<Chunk> chunks, long from, long to) {
        if (chunks == null || to <= from) return 0;
        double sum = 0;
        for (Chunk c : chunks) {
            long a = Math.max(from, c.start);
            long b = Math.min(to, c.end);
            if (b <= a) continue;
            double part = (double) (b - a) / (double) (c.end - c.start);
            sum += c.count * part;
        }
        return Math.round(sum);
    }
}
