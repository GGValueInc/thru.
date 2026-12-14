package de.ggvalueinc.thru;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.UriMatcher;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schreibgeschützte Auskunft für andere Apps auf demselben Telefon.
 *
 * Der Provider liegt hinter einer Installations-Berechtigung; die eigentlichen
 * Daten gibt es nur, wenn der Nutzer die jeweilige Laufzeit-Berechtigung erteilt
 * hat. Es gibt keinen Schreibweg und keine Netzverbindung — alles bleibt IPC
 * zwischen zwei Apps auf diesem Gerät.
 */
public class TimelineProvider extends ContentProvider {

    public static final String AUTHORITY = "de.ggvalueinc.thru.provider";

    public static final Uri VISITS = Uri.parse("content://" + AUTHORITY + "/visits");
    public static final Uri TRIPS = Uri.parse("content://" + AUTHORITY + "/trips");
    public static final Uri SAMPLES = Uri.parse("content://" + AUTHORITY + "/samples");
    public static final Uri DAYS = Uri.parse("content://" + AUTHORITY + "/days");

    public static final String P_READ = "de.ggvalueinc.thru.permission.READ";
    public static final String P_VISITS = "de.ggvalueinc.thru.permission.READ_VISITS";
    public static final String P_TRIPS = "de.ggvalueinc.thru.permission.READ_TRIPS";
    public static final String P_SAMPLES = "de.ggvalueinc.thru.permission.READ_SAMPLES";

    /** Höchster Zeitraum einer Abfrage; mehr gibt es nur in Stücken. */
    public static final long MAX_SPAN_MS = 62L * 86400000L;

    private static final int ID_VISITS = 1, ID_TRIPS = 2, ID_SAMPLES = 3, ID_DAYS = 4;

    private static final UriMatcher MATCHER = new UriMatcher(UriMatcher.NO_MATCH);

    static {
        MATCHER.addURI(AUTHORITY, "visits", ID_VISITS);
        MATCHER.addURI(AUTHORITY, "trips", ID_TRIPS);
        MATCHER.addURI(AUTHORITY, "samples", ID_SAMPLES);
        MATCHER.addURI(AUTHORITY, "days", ID_DAYS);
    }

    public static final String[] COLS_VISITS = {"_id", "start", "end", "duration_ms", "name", "kind", "lat", "lon", "steps"};
    public static final String[] COLS_TRIPS = {"_id", "start", "end", "duration_ms", "mode", "distance_m", "steps"};
    public static final String[] COLS_SAMPLES = {"_id", "ts", "lat", "lon", "accuracy", "speed"};
    public static final String[] COLS_DAYS = {"_id", "date", "distance_m", "steps", "stops", "trips", "first_ms", "last_ms"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        int id = MATCHER.match(uri);
        if (id == 0) throw new IllegalArgumentException("unknown uri: " + uri);

        // Die Tagesübersicht fasst Orte und Wege zusammen, deshalb beide Rechte.
        String[] perms = id == ID_VISITS ? new String[]{P_VISITS}
                : id == ID_TRIPS ? new String[]{P_TRIPS}
                : id == ID_SAMPLES ? new String[]{P_SAMPLES}
                : new String[]{P_VISITS, P_TRIPS};
        for (String perm : perms) {
            if (getContext().checkCallingPermission(perm)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("missing " + perm);
            }
        }

        long now = System.currentTimeMillis();
        long from = parse(uri.getQueryParameter("from"), now - 86400000L);
        long to = parse(uri.getQueryParameter("to"), now);
        if (to <= from) throw new IllegalArgumentException("to must be after from");
        if (to - from > MAX_SPAN_MS) throw new IllegalArgumentException("span above 62 days");

        Db db = new Db(getContext());
        Bridge bridge = new Bridge(getContext(), db);
        List<Seg.P> pts = db.range(from, to);
        if (id != ID_SAMPLES) bridge.warmSteps(from, to);   // Schritte für den nächsten Aufruf

        MatrixCursor c;
        if (id == ID_SAMPLES) {
            c = new MatrixCursor(COLS_SAMPLES, pts.size());
            int n = 0;
            for (Seg.P p : pts) {
                c.addRow(new Object[]{n++, p.ts, p.lat, p.lon, p.acc, p.spd});
            }
        } else if (id == ID_DAYS) {
            c = new MatrixCursor(COLS_DAYS);
            int n = 0;
            for (Map.Entry<Long, List<Seg.P>> e : byDay(pts).entrySet()) {
                long start = e.getKey();
                List<Seg.P> day = e.getValue();
                List<Places.Item> chain = bridge.chainBetween(start, start + 86400000L, day);
                double dist = 0;
                int stops = 0, trips = 0;
                long first = 0, last = 0;
                for (Places.Item it : chain) {
                    if (it.stop) { stops++; }
                    else { trips++; dist += it.leg.dist; }
                    long s0 = it.stop ? it.at.start : it.leg.start;
                    long e0 = it.stop ? it.at.end : it.leg.end;
                    if (first == 0 || s0 < first) first = s0;
                    if (e0 > last) last = e0;
                }
                c.addRow(new Object[]{n++, dateOf(start), Math.round(dist),
                        bridge.cachedSteps(start, start + 86400000L), stops, trips, first, last});
            }
        } else {
            boolean visits = id == ID_VISITS;
            c = new MatrixCursor(visits ? COLS_VISITS : COLS_TRIPS);
            int n = 0;
            for (Map.Entry<Long, List<Seg.P>> e : byDay(pts).entrySet()) {
                long start = e.getKey();
                List<Places.Item> chain = bridge.chainBetween(start, start + 86400000L, e.getValue());
                for (Places.Item it : chain) {
                    if (visits != it.stop) continue;
                    if (visits) {
                        c.addRow(new Object[]{n++, it.at.start, it.at.end, it.at.end - it.at.start,
                                it.at.name, it.at.kind == null ? "" : it.at.kind,
                                it.at.lat, it.at.lon, bridge.cachedSteps(it.at.start, it.at.end)});
                    } else {
                        c.addRow(new Object[]{n++, it.leg.start, it.leg.end, it.leg.end - it.leg.start,
                                it.leg.mode, Math.round(it.leg.dist),
                                bridge.cachedSteps(it.leg.start, it.leg.end)});
                    }
                }
            }
        }
        if (getContext() != null) c.setNotificationUri(getContext().getContentResolver(), uri);
        Log.w("API", "query " + uri.getPath() + " " + c.getCount() + " rows");
        return c;
    }

    /** Punkte nach lokalem Tagesbeginn gruppieren, Reihenfolge aufsteigend. */
    private static Map<Long, List<Seg.P>> byDay(List<Seg.P> pts) {
        Map<Long, List<Seg.P>> out = new LinkedHashMap<>();
        Calendar c = Calendar.getInstance();
        for (Seg.P p : pts) {
            c.setTimeInMillis(p.ts);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            long start = c.getTimeInMillis();
            List<Seg.P> list = out.get(start);
            if (list == null) { list = new ArrayList<>(); out.put(start, list); }
            list.add(p);
        }
        return out;
    }

    private static String dateOf(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        return f.format(new java.util.Date(ms));
    }

    private static long parse(String s, long fallback) {
        if (s == null || s.trim().isEmpty()) return fallback;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return fallback; }
    }

    // ---- Kein Schreibweg -----------------------------------------------------

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException("read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException("read-only");
    }

    @Override
    public String getType(Uri uri) {
        int id = MATCHER.match(uri);
        String base = "vnd.android.cursor.dir/vnd.de.ggvalueinc.thru.";
        if (id == ID_VISITS) return base + "visits";
        if (id == ID_TRIPS) return base + "trips";
        if (id == ID_SAMPLES) return base + "samples";
        if (id == ID_DAYS) return base + "days";
        return null;
    }
}
