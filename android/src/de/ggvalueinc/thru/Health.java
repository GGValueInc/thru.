package de.ggvalueinc.thru;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.health.connect.AggregateRecordsRequest;
import android.health.connect.AggregateRecordsResponse;
import android.health.connect.HealthConnectManager;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.AggregationType;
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
    /** Weitere Rechte. Fehlen sie, fragen wir den Typ gar nicht erst ab — Health Connect
     *  antwortet sonst je Tag mit ERROR_SECURITY (Code 5) und flutet das Protokoll
     *  (Flos Log 23.12.: 18 Zeilen "aggregate failed: 5" pro Import). */
    public static final String PERM_DISTANCE = "android.permission.health.READ_DISTANCE";
    public static final String PERM_CALORIES = "android.permission.health.READ_TOTAL_CALORIES_BURNED";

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

    /** Ist ein einzelnes Health-Recht erteilt? */
    public static boolean granted(Context ctx, String permission) {
        if (Build.VERSION.SDK_INT < 34) return false;
        try {
            return ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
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
                        java.util.List<String> want = new java.util.ArrayList<>();
                        want.add(PERM);
                        if (!granted(act, PERM_DISTANCE)) want.add(PERM_DISTANCE);
                        if (!granted(act, PERM_CALORIES)) want.add(PERM_CALORIES);
                        act.requestPermissions(want.toArray(new String[0]), 7);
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

            readPage(mgr, from, to, 0, new ArrayList<Chunk>(), new long[]{0}, ui, cb, 1,
                    new java.util.HashSet<Long>(), new java.util.LinkedHashMap<String, long[]>());
        } catch (Throwable t) {
            Log.w("HC", "read threw: " + t);
            cb.done(null, "error " + t.getClass().getSimpleName());
        }
    }

    /**
     * Liest die aggregierten (deduplizierten) Schritte eines Zeitraums.
     * Health Connect bildet bei mehreren Quellen selbst die Summe, ohne
     * Doppelzählung — das ist der korrekte Weg für kumulative Datentypen.
     */
    public static void readTotal(final Context ctx, final long from, final long to, final Callback cb) {
        if (!available(ctx)) { cb.done(null, "unavailable"); return; }
        if (!granted(ctx)) { cb.done(null, "denied"); return; }
        final Handler ui = new Handler(Looper.getMainLooper());
        try {
            HealthConnectManager mgr =
                    (HealthConnectManager) ctx.getSystemService(Context.HEALTHCONNECT_SERVICE);
            if (mgr == null) { cb.done(null, "unavailable"); return; }

            AggregateRecordsRequest<Long> req = new AggregateRecordsRequest.Builder<Long>(
                    new TimeInstantRangeFilter.Builder()
                            .setStartTime(Instant.ofEpochMilli(from))
                            .setEndTime(Instant.ofEpochMilli(to))
                            .build())
                    .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL)
                    .build();

            mgr.aggregate(req, EXEC, new OutcomeReceiver<AggregateRecordsResponse<Long>, android.health.connect.HealthConnectException>() {
                @Override
                public void onResult(AggregateRecordsResponse<Long> res) {
                    Long total = res.get(StepsRecord.STEPS_COUNT_TOTAL);
                    long count = total != null ? total.longValue() : 0L;
                    Log.w("HC", "aggregate steps: " + count);
                    // Wer hatte beigetragen — die Frage hinter der Uhr-Verzoegerung.
                    StringBuilder srcs = new StringBuilder();
                    try {
                        for (android.health.connect.datatypes.DataOrigin o
                                : res.getDataOrigins(StepsRecord.STEPS_COUNT_TOTAL)) {
                            if (srcs.length() > 0) srcs.append(", ");
                            String p = o.getPackageName();
                            srcs.append(p.substring(Math.max(0, p.lastIndexOf('.') + 1)));
                        }
                    } catch (Throwable t2) { }
                    if (srcs.length() > 0) Log.w("HC", "aggregate sources: " + srcs);
                    ui.post(new Runnable() { public void run() {
                        cb.done(java.util.Collections.singletonList(new Chunk(from, to, count)), null);
                    }});
                }
                @Override
                public void onError(android.health.connect.HealthConnectException e) {
                    Log.w("HC", "aggregate failed: code " + e.getErrorCode() + " " + e.getMessage());
                    ui.post(new Runnable() { public void run() {
                        cb.done(null, "error " + e.getErrorCode());
                    }});
                }
            });
        } catch (Throwable t) {
            Log.w("HC", "aggregate threw: " + t);
            cb.done(null, "error " + t.getClass().getSimpleName());
        }
    }

    /** Obergrenze je Abfrage: 40 Seiten zu 5.000 Datensaetzen. */
    private static final int MAX_PAGES = 40;

    /** Eine Seite holen; bei vorhandenem Token weiterblättern, bis alles da ist. */
    private static void readPage(final HealthConnectManager mgr, final long from, final long to,
                                 final long token, final List<Chunk> all, final long[] total,
                                 final Handler ui, final Callback cb, final int page,
                                 final java.util.Set<Long> seen,
                                 final java.util.LinkedHashMap<String, long[]> origins) {
        if (!seen.add(token)) {
            // Derselbe Token noch einmal: die API macht keinen Fortschritt. Abbrechen,
            // sonst haengen dieselben Datensaetze doppelt in der Summe.
            // Kein Warnfall: die API liefert am Ende denselben Token zurück. Nur beim
            // ersten Abruf notieren, sonst füllt die Zeile das Protokoll.
            if (page == 1) Log.w("HC", "single page, token repeats (normal)");
            ui.post(new Runnable() { public void run() { cb.done(all, null); } });
            return;
        }
        try {
            mgr.readRecords(request(from, to, token), EXEC,
                    new OutcomeReceiver<ReadRecordsResponse<StepsRecord>, android.health.connect.HealthConnectException>() {
                @Override
                public void onResult(ReadRecordsResponse<StepsRecord> res) {
                    for (StepsRecord r : res.getRecords()) {
                        long s = r.getStartTime().toEpochMilli();
                        long e = r.getEndTime().toEpochMilli();
                        long c = r.getCount();
                        if (e <= s || c <= 0) continue;
                        all.add(new Chunk(s, e, c));
                        total[0] += c;
                        // Welche App hat geliefert und wann zuletzt? Nur fuer das Protokoll.
                        try {
                            String origin = r.getMetadata().getDataOrigin().getPackageName();
                            long[] o = origins.get(origin);
                            if (o == null) { o = new long[]{0, 0, 0}; origins.put(origin, o); }
                            o[0]++; o[1] += c; if (e > o[2]) o[2] = e;
                        } catch (Throwable t2) { }
                    }
                    long next = res.getNextPageToken();
                    if (next != 0 && page < MAX_PAGES) {
                        readPage(mgr, from, to, next, all, total, ui, cb, page + 1, seen, origins);
                        return;
                    }
                    if (next != 0) Log.w("HC", "Seitengrenze " + MAX_PAGES + " erreicht, Rest fehlt");
                    Log.w("HC", "steps read: " + all.size() + " records, " + total[0] + " steps, "
                            + page + " page(s)");
                    StringBuilder srcs = new StringBuilder();
                    int shown = 0;
                    for (java.util.Map.Entry<String, long[]> en : origins.entrySet()) {
                        if (shown++ >= 5) { srcs.append(", …"); break; }
                        if (srcs.length() > 0) srcs.append(", ");
                        long[] o = en.getValue();
                        String pkg = en.getKey();
                        srcs.append(pkg.substring(Math.max(0, pkg.lastIndexOf('.') + 1)))
                            .append("#rec").append(o[0]).append(" steps").append(o[1])
                            .append(" write-").append(new java.text.SimpleDateFormat(
                                    "HH:mm", java.util.Locale.US).format(new java.util.Date(o[2])));
                    }
                    if (srcs.length() > 0) Log.w("HC", "steps sources: " + srcs);
                    ui.post(new Runnable() { public void run() { cb.done(all, null); } });
                }

                @Override
                public void onError(android.health.connect.HealthConnectException e) {
                    Log.w("HC", "read failed auf Seite " + page + ": code " + e.getErrorCode()
                            + " " + e.getMessage());
                    final String msg = "error " + e.getErrorCode();
                    ui.post(new Runnable() { public void run() {
                        // Teildaten behalten, aber den Fehler nicht verschweigen.
                        if (!all.isEmpty()) cb.done(all, msg); else cb.done(null, msg);
                    } });
                }
            });
        } catch (Throwable t) {
            Log.w("HC", "page " + page + " threw: " + t);
            final String msg = "error " + t.getClass().getSimpleName();
            ui.post(new Runnable() { public void run() {
                if (!all.isEmpty()) cb.done(all, msg); else cb.done(null, msg);
            } });
        }
    }

    /** Anfrage bauen; ab der zweiten Seite mit Fortsetzungs-Token. */
    private static ReadRecordsRequestUsingFilters<StepsRecord> request(long from, long to, long token) {
        ReadRecordsRequestUsingFilters.Builder<StepsRecord> b =
                new ReadRecordsRequestUsingFilters.Builder<>(StepsRecord.class)
                        .setTimeRangeFilter(new TimeInstantRangeFilter.Builder()
                                .setStartTime(Instant.ofEpochMilli(from))
                                .setEndTime(Instant.ofEpochMilli(to))
                                .build())
                        .setAscending(true)
                        .setPageSize(5000);
        if (token != 0) b.setPageToken(token);
        return b.build();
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
