package de.ggvalueinc.thru;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Gibt Aufzeichnungen als Datei aus, damit andere Programme oder ein Bot damit
 * arbeiten können. Der Weg nach draußen ist das Teilen-Menü: die App selbst
 * verschickt nichts.
 *
 * <p>Formate: GPX (ein Segment je Abschnitt), JSON im eigenen Format, GeoJSON
 * (RFC 7946) und CSV für Tabellen. Zeiträume gehen über mehrere Tage; im GPX
 * wird daraus ein Track je Tag.</p>
 */
public class Export {

    /** JSON mit Punkten und Abschnitten, oder GPX für Karten und Sport-Apps. */
    public static String day(Context ctx, Db db, boolean gpx, String date) {
        long[] span = span(date);
        return build(db, gpx ? "gpx" : "json", span[0], span[1]);
    }

    /** Zeitraum: von {@code fromDate} (yyyy-MM-dd) über {@code days} Tage. */
    public static String range(Db db, String format, String fromDate, int days) {
        // fromDate ist der letzte Tag des Zeitraums: "7 Tage" = sechs Tage davor plus dieser Tag.
        long[] span = span(fromDate);
        long from = span[0];
        for (int i = 1; i < Math.max(1, days); i++) from = Days.prev(from);
        return build(db, format, from, span[1]);
    }

    /** Dateiname für einen Export; Datum und Spanne bleiben im Namen lesbar. */
    public static String fileName(String format, String fromDate, int days) {
        String tag = (fromDate == null || fromDate.length() != 10)
                ? new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date())
                : fromDate;
        String ext = (format == null || format.isEmpty()) ? "gpx" : format;
        return days > 1 ? "thru-" + tag + "_" + days + "d." + ext : "thru-" + tag + "." + ext;
    }

    /** Mitternacht des Tages und Mitternacht des Folgetages, lokale Zeit. */
    public static long[] span(String date) {
        Calendar c = Calendar.getInstance();
        if (date != null && date.length() == 10) {
            try {
                SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                f.setLenient(false);
                c.setTime(f.parse(date));
            } catch (Exception ignored) { }
        }
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long from = c.getTimeInMillis();
        return new long[]{from, Days.next(from)};
    }

    /** Baut den Inhalt eines Exports für den Zeitraum [from, to). */
    public static String build(Db db, String format, long from, long to) {
        List<Seg.P> pts = db.range(from, to);
        List<Seg.S> segs = Seg.build(pts);
        String f = format == null ? "gpx" : format;
        if ("json".equals(f)) return json(from, to, pts, segs);
        if ("geojson".equals(f)) return geojson(from, to, pts, segs);
        if ("csv".equals(f)) return csv(pts);
        return gpx(from, to, pts, segs);
    }

    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static String day(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /** GPX 1.1: ein Track je Tag, ein Segment je erkanntem Abschnitt. */
    private static String gpx(long from, long to, List<Seg.P> pts, List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder(pts.size() * 90 + 600);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"thru\">\n");
        sb.append("  <metadata><name>").append(day(from));
        if (!day(from).equals(day(to - 1))) sb.append(" - ").append(day(to - 1));
        sb.append("</name></metadata>\n");

        // Punkte nach Tagen gruppieren, damit jeder Tag ein eigener Track bleibt.
        java.util.TreeMap<String, List<Seg.P>> byDay = new java.util.TreeMap<>();
        for (Seg.P p : pts) {
            List<Seg.P> d = byDay.get(day(p.ts));
            if (d == null) { d = new java.util.ArrayList<>(); byDay.put(day(p.ts), d); }
            d.add(p);
        }
        for (java.util.Map.Entry<String, List<Seg.P>> e : byDay.entrySet()) {
            long first = e.getValue().get(0).ts;
            long last = e.getValue().get(e.getValue().size() - 1).ts;
            sb.append("  <trk><name>").append(e.getKey()).append("</name>\n");
            for (Seg.S s : segs) {
                if (s.end < first || s.start > last) continue;
                sb.append("    <trkseg>\n");
                for (Seg.P p : e.getValue()) {
                    if (p.ts < s.start || p.ts > s.end) continue;
                    sb.append("      <trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\">");
                    sb.append("<time>").append(iso(p.ts)).append("</time>");
                    if (p.acc > 0) sb.append("<hdop>").append(Math.round(p.acc)).append("</hdop>");
                    sb.append("</trkpt>\n");
                }
                sb.append("      <extensions><segment mode=\"").append(esc(s.mode))
                  .append("\" dist=\"").append(Math.round(s.dist)).append("\"/></extensions>\n");
                sb.append("    </trkseg>\n");
            }
            sb.append("  </trk>\n");
        }
        sb.append("</gpx>\n");
        return sb.toString();
    }

    /** Eigene JSON-Form: Punkte und Abschnitte, dazu die Spanne. */
    private static String json(long from, long to, List<Seg.P> pts, List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder(pts.size() * 70 + 1024);
        sb.append("{\"app\":\"thru\",\"version\":2,");
        sb.append("\"from\":\"").append(day(from)).append("\",");
        sb.append("\"to\":\"").append(day(to - 1)).append("\",");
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

    /** GeoJSON: ein LineString je Abschnitt, damit die Art am Stück bleibt. */
    private static String geojson(long from, long to, List<Seg.P> pts, List<Seg.S> segs) {
        StringBuilder sb = new StringBuilder(pts.size() * 55 + 1024);
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[");
        boolean first = true;
        for (Seg.S s : segs) {
            java.util.List<Seg.P> inner = new java.util.ArrayList<>();
            for (Seg.P p : pts) if (p.ts >= s.start && p.ts <= s.end) inner.add(p);
            if (inner.size() < 2) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"type\":\"Feature\",\"properties\":{\"date\":\"").append(day(s.start))
              .append("\",\"mode\":\"").append(s.mode)
              .append("\",\"start\":").append(s.start)
              .append(",\"end\":").append(s.end)
              .append(",\"dist\":").append(Math.round(s.dist)).append("},");
            sb.append("\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
            for (int i = 0; i < inner.size(); i++) {
                Seg.P p = inner.get(i);
                if (i > 0) sb.append(',');
                sb.append('[').append(p.lon).append(',').append(p.lat).append(']');
            }
            sb.append("]}}");
        }
        sb.append("]}");
        return sb.toString();
    }

    /** CSV für Tabellen: Zeitstempel in Millisekunden, Genauigkeit in Metern. */
    private static String csv(List<Seg.P> pts) {
        StringBuilder sb = new StringBuilder(pts.size() * 50 + 128);
        sb.append("ts,iso,lat,lon,acc,spd,cad,mot\n");
        for (Seg.P p : pts) {
            sb.append(p.ts).append(',').append(iso(p.ts)).append(',')
              .append(p.lat).append(',').append(p.lon).append(',')
              .append(Math.round(p.acc)).append(',')
              .append(Math.round(p.spd * 10) / 10.0).append(',')
              .append(p.cad).append(',')
              .append(Math.round(p.mot * 100) / 100.0).append('\n');
        }
        return sb.toString();
    }
}
