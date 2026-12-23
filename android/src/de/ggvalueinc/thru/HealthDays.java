package de.ggvalueinc.thru;

import android.content.Context;
import android.health.connect.AggregateRecordsRequest;
import android.health.connect.AggregateRecordsResponse;
import android.health.connect.HealthConnectManager;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.DistanceRecord;
import android.health.connect.datatypes.StepsRecord;
import android.health.connect.datatypes.TotalCaloriesBurnedRecord;
import android.health.connect.datatypes.units.Energy;
import android.health.connect.datatypes.units.Length;
import android.os.Handler;
import android.os.Looper;

import java.time.Instant;
import java.util.concurrent.Executor;

/**
 * Holt die Tageswerte aus Health Connect und legt sie in der Tabelle {@code health_days} ab.
 *
 * <p>Der Unterschied zur bisherigen Abfrage: Sie läuft <b>einmal je Tag</b> und schreibt das
 * Ergebnis fest. Vorher wurde bei jedem Aufbau live gefragt, und weil das asynchron war,
 * überschrieben sich die Antworten beim Blättern — ein Tag zeigte die Schritte eines
 * anderen (Log 22.12.: 8230, 8975, 6015 innerhalb von 32 Sekunden, danach 16460 für einen
 * Tag mit 7288).</p>
 *
 * <p>Der Abgleich ist wiederholbar: Ein zweiter Lauf ergänzt nur, was fehlt, und
 * überschreibt einen vorhandenen Wert nicht mit einer unvollständigen Antwort. Deshalb
 * lässt sich damit auch nachträglich aufräumen, was in der Vergangenheit falsch war.</p>
 *
 * <p>Health Connect ist bei den Aggregattypen streng typisiert: Schritte und Puls liefern
 * {@code Long}, Distanz eine {@code Length}, Energie eine {@code Energy}. Deshalb je
 * Datentyp eine eigene Abfrage statt einer gemeinsamen.</p>
 */
public final class HealthDays {

    private static final Executor EXEC = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** Ob in diesem Lauf schon ein Aggregat-Fehler gemeldet wurde. */
    private static final java.util.concurrent.atomic.AtomicBoolean REPORTED =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private HealthDays() {
    }

    /** Ergebnis eines Abgleichs. */
    public interface Done {
        void done(int daysWritten, String error);
    }

    /** Zwischenstand: wie viele Tage von wie vielen schon geschrieben sind. */
    public interface Progress {
        void progress(int done, int total);
    }

    /** Gleicht die Tage von {@code fromDay} bis {@code toDay} ab (jeweils lokale Mitternacht). */
    public static void sync(final Context ctx, final long fromDay, final long toDay, final Done done) {
        sync(ctx, fromDay, toDay, null, done);
    }

    /** Wie oben, meldet zusaetzlich den Fortschritt je Tag. */
    public static void sync(final Context ctx, final long fromDay, final long toDay,
                            final Progress progress, final Done done) {
        final Handler ui = new Handler(Looper.getMainLooper());
        if (!Health.available(ctx)) { ui.post(() -> done.done(0, "unavailable")); return; }
        if (!Health.granted(ctx)) { ui.post(() -> done.done(0, "denied")); return; }
        final HealthConnectManager mgr =
                (HealthConnectManager) ctx.getSystemService(Context.HEALTHCONNECT_SERVICE);
        if (mgr == null) { ui.post(() -> done.done(0, "unavailable")); return; }

        REPORTED.set(false);
        final boolean wantDist = Health.granted(ctx, Health.PERM_DISTANCE);
        final boolean wantKcal = Health.granted(ctx, Health.PERM_CALORIES);
        new Thread(() -> {
            final Db db = new Db(ctx.getApplicationContext());
            int written = 0;
            String error = null;
            // Gesamtzahl der Tage fuer den Fortschritt (Kalender, nicht 24-Stunden-Schritte).
            int total = 0;
            for (long d = fromDay; d < toDay && total < 2000; d = Days.next(d)) total++;
            long day = fromDay;
            int guard = 0;
            int handled = 0;
            while (day < toDay && guard++ < 400) {
                long next = Days.next(day);
                try {
                    long steps = stepsOf(mgr, day, next);
                    double dist = wantDist ? distanceOf(mgr, day, next) : -1;
                    double kcal = wantKcal ? caloriesOf(mgr, day, next) : -1;
                    if (steps >= 0 || dist >= 0 || kcal >= 0) {
                        db.putHealthDay(day, steps, dist, kcal, -1, -1, -1, -1, "health-connect");
                        written++;
                    }
                    // Einzelrecords mitnehmen: damit lassen sich die Schritte spaeter auf
                    // Wege und Aufenthalte verteilen, ohne erneut zu fragen.
                    java.util.List<long[]> chunks = chunksOf(mgr, day, next);
                    if (!chunks.isEmpty()) db.putHealthChunks(day, chunks);
                    handled++;
                    if (progress != null) {
                        final int h = handled, t = total;
                        ui.post(() -> progress.progress(h, t));
                    }
                } catch (Throwable t) {
                    if (error == null) {
                        error = "error " + t.getClass().getSimpleName();
                        Log.w("HC", "day " + day + " failed: " + t);
                    }
                }
                day = next;
            }
            db.close();
            final int w = written;
            final String e = error;
            Log.w("HC", "days synced: " + w + (e == null ? "" : " (" + e + ")"));
            ui.post(() -> done.done(w, e));
        }, "health-days-sync").start();
    }

    /** Einmaliger Nachlauf für alle Tage, an denen die App Messpunkte hat. */
    public static void backfill(final Context ctx, final Done done) {
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Db db = new Db(ctx.getApplicationContext());
            java.util.List<Long> days = db.daysWithPoints();
            db.close();
            if (days.isEmpty()) { ui.post(() -> done.done(0, null)); return; }
            long first = days.get(0);
            long last = days.get(days.size() - 1);
            // Zwei Tage Vorlauf, damit ein Tag, der um Mitternacht beginnt, mitkommt.
            sync(ctx, first, Days.next(Days.next(last)), done);
        }, "health-days-backfill").start();
    }

    // ---- einzelne Abfragen --------------------------------------------------

    private static TimeInstantRangeFilter range(long from, long to) {
        return new TimeInstantRangeFilter.Builder()
                .setStartTime(Instant.ofEpochMilli(from))
                .setEndTime(Instant.ofEpochMilli(to))
                .build();
    }

    /**
     * Wartet auf eine Aggregat-Antwort. Health Connect liefert die Antwort nur über einen
     * Rückruf; da der Abgleich auf einem eigenen Thread läuft, ist Warten hier zulässig
     * und hält die Reihenfolge einfach.
     */
    private static <T> AggregateRecordsResponse<T> await(
            HealthConnectManager mgr, AggregateRecordsRequest<T> req) throws Exception {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicBoolean reported = REPORTED;
        final java.util.concurrent.atomic.AtomicReference<AggregateRecordsResponse<T>> out =
                new java.util.concurrent.atomic.AtomicReference<>();
        mgr.aggregate(req, EXEC, new android.os.OutcomeReceiver<AggregateRecordsResponse<T>,
                android.health.connect.HealthConnectException>() {
            @Override
            public void onResult(AggregateRecordsResponse<T> result) {
                out.set(result);
                latch.countDown();
            }

            @Override
            public void onError(android.health.connect.HealthConnectException e) {
                // Einmal reicht: fehlt ein Recht, wiederholt sich das fuer jeden Tag.
                if (reported.compareAndSet(false, true)) {
                    Log.w("HC", "aggregate failed: " + e.getErrorCode()
                            + " (missing permission? " + e.getMessage() + ")");
                }
                latch.countDown();
            }
        });
        if (!latch.await(20, java.util.concurrent.TimeUnit.SECONDS)) {
            throw new IllegalStateException("timeout");
        }
        return out.get();
    }

    /**
     * Die einzelnen Schritt-Records eines Tages, ueber alle Seiten.
     *
     * <p>Health Connect liefert hoechstens 5000 Datensaetze je Seite; ein Tag mit vielen
     * kurzen Messfenstern kann mehr haben. Deshalb wird geblaettert, bis kein Token mehr
     * kommt — hoechstens 20 Seiten, damit ein Fehler in der API nicht endlos laeuft.</p>
     */
    private static java.util.List<long[]> chunksOf(HealthConnectManager mgr, long from, long to) {
        java.util.List<long[]> out = new java.util.ArrayList<>();
        long token = 0;
        for (int page = 0; page < 20; page++) {
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicReference<android.health.connect.ReadRecordsResponse<
                    android.health.connect.datatypes.StepsRecord>> res = new java.util.concurrent.atomic.AtomicReference<>();
            android.health.connect.ReadRecordsRequestUsingFilters.Builder<
                    android.health.connect.datatypes.StepsRecord> b =
                    new android.health.connect.ReadRecordsRequestUsingFilters.Builder<>(
                            android.health.connect.datatypes.StepsRecord.class)
                            .setTimeRangeFilter(range(from, to))
                            .setAscending(true)
                            .setPageSize(5000);
            if (token != 0) b.setPageToken(token);
            mgr.readRecords(b.build(), EXEC,
                    new android.os.OutcomeReceiver<android.health.connect.ReadRecordsResponse<
                            android.health.connect.datatypes.StepsRecord>,
                            android.health.connect.HealthConnectException>() {
                        @Override
                        public void onResult(android.health.connect.ReadRecordsResponse<
                                android.health.connect.datatypes.StepsRecord> r) {
                            res.set(r);
                            latch.countDown();
                        }

                        @Override
                        public void onError(android.health.connect.HealthConnectException e) {
                            latch.countDown();
                        }
                    });
            try {
                if (!latch.await(20, java.util.concurrent.TimeUnit.SECONDS)) break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            android.health.connect.ReadRecordsResponse<android.health.connect.datatypes.StepsRecord> r = res.get();
            if (r == null) break;
            for (android.health.connect.datatypes.StepsRecord rec : r.getRecords()) {
                long s = rec.getStartTime().toEpochMilli();
                long e = rec.getEndTime().toEpochMilli();
                if (e > s && rec.getCount() > 0) out.add(new long[]{s, e, rec.getCount()});
            }
            long nextToken = r.getNextPageToken();
            if (nextToken == 0 || nextToken == token) break;
            token = nextToken;
        }
        return out;
    }

    private static long stepsOf(HealthConnectManager mgr, long from, long to) throws Exception {
        AggregateRecordsRequest<Long> req = new AggregateRecordsRequest.Builder<Long>(range(from, to))
                .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL)
                .build();
        AggregateRecordsResponse<Long> res = await(mgr, req);
        if (res == null) return -1;
        Long v = res.get(StepsRecord.STEPS_COUNT_TOTAL);
        return v == null ? -1 : v;
    }

    private static double distanceOf(HealthConnectManager mgr, long from, long to) throws Exception {
        AggregateRecordsRequest<Length> req = new AggregateRecordsRequest.Builder<Length>(range(from, to))
                .addAggregationType(DistanceRecord.DISTANCE_TOTAL)
                .build();
        AggregateRecordsResponse<Length> res = await(mgr, req);
        if (res == null) return -1;
        Length v = res.get(DistanceRecord.DISTANCE_TOTAL);
        return v == null ? -1 : v.getInMeters();
    }

    private static double caloriesOf(HealthConnectManager mgr, long from, long to) throws Exception {
        AggregateRecordsRequest<Energy> req = new AggregateRecordsRequest.Builder<Energy>(range(from, to))
                .addAggregationType(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
                .build();
        AggregateRecordsResponse<Energy> res = await(mgr, req);
        if (res == null) return -1;
        Energy v = res.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL);
        return v == null ? -1 : v.getInCalories();
    }
}
