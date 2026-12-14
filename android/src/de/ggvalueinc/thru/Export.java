package de.ggvalueinc.thru;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Gibt einen Tag als Text aus, damit andere Programme oder ein Bot damit arbeiten
 * können. Der Weg nach draußen ist das Teilen-Menü: die App selbst verschickt nichts.
 */
public class Export {

    /** JSON mit Punkten und Abschnitten, oder GPX für Karten und Sport-Apps. */
    public static String day(Context ctx, Db db, boolean gpx) {
        return day(ctx, db, gpx, null);
    }

    /** Wie oben, aber fuer einen gewaehlten Tag (yyyy-MM-dd) statt immer heute. */
    public static String day(Context ctx, Db db, boolean gpx, String date) {
        Calendar c = Calendar.getInstance();
        if (date != null && date.length() == 10) {
            try {
                c.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date));
            } catch (Exception ignored) { }
        }
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long from = c.getTimeInMillis();
        long to = Days.next(from);

        List<Seg.P> pts = db.range(from, to);
        List<Seg.S> segs = Seg.build(pts);
        String tag = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(from));
        return gpx ? gpx(tag, pts, segs) : json(tag, pts, segs);
    }

    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static String gpx(String date, List<Seg.P> pts, List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder(pts.size() * 90 + 400);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"Timeline\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <metadata><name>").append(date).append("</name></metadata>\n");
        sb.append("  <trk><name>").append(date).append("</name><trkseg>\n");
        for (Seg.P p : pts) {
            sb.append("    <trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\">");
            sb.append("<time>").append(iso(p.ts)).append("</time>");
            if (p.acc > 0) sb.append("<hdop>").append(Math.round(p.acc)).append("</hdop>");
            sb.append("</trkpt>\n");
        }
        sb.append("  </trkseg></trk>\n");
        for (Seg.S s : segs) {
            if (Seg.STILL.equals(s.mode)) continue;
            sb.append("  <wpt lat=\"0\" lon=\"0\"><name>").append(s.mode).append("</name></wpt>\n");
        }
        sb.append("</gpx>\n");
        return sb.toString();
    }

    private static String json(String date, List<Seg.P> pts, List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder(pts.size() * 70 + 512);
        sb.append("{\"date\":\"").append(date).append("\",\"app\":\"Timeline\",\"version\":1,");
        sb.append("\"points\":[");
        for (int i = 0; i < pts.size(); i++) {
            Seg.P p = pts.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"t\":").append(p.ts)
              .append(",\"lat\":").append(p.lat)
              .append(",\"lon\":").append(p.lon)
              .append(",\"acc\":").append(Math.round(p.acc)).append('}');
        }
        sb.append("],\"segments\":[");
        for (int i = 0; i < segs.size(); i++) {
            Seg.S s = segs.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"mode\":\"").append(s.mode)
              .append("\",\"start\":").append(s.start)
              .append(",\"end\":").append(s.end)
              .append(",\"dist\":").append(Math.round(s.dist)).append('}');
        }
        sb.append("]}");
        return sb.toString();
    }
}
