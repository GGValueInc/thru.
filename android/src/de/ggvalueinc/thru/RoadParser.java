package de.ggvalueinc.thru;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

/**
 * Liest das Straßennetz eines Kartenpakets streamend aus der Datei, ohne das JSON
 * vollständig im Speicher zu halten. Reine Rechnung ohne Android-Abhängigkeit,
 * damit sie sich am Rechner gegen ein echtes Paket prüfen lässt.
 *
 * <p>Erwartetes Format: {@code {"roads":[[cls,[[lat,lon],[lat,lon],...]],...]}}</p>
 */
public final class RoadParser {

    /** Nimmt eine Straße entgegen: Klasse plus Koordinaten als lat,lon,lat,lon,… */
    public interface Sink {
        void road(int cls, double[] coords);
    }

    private RoadParser() { }

    public static int parse(File f, Sink sink) throws Exception {
        InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 18);
        try {
            return parse(in, sink);
        } finally {
            try { in.close(); } catch (Exception ignored) { }
        }
    }

    /** Liefert die Zahl der gelesenen Straßen, 0 wenn kein roads-Array gefunden wurde. */
    public static int parse(InputStream in, Sink sink) throws Exception {
        Pull p = new Pull(in);
        if (!p.seekRoads()) return 0;
        int count = 0;
        while (true) {
            // Jedes Element beginnt mit der öffnenden Klammer, danach folgt die Klasse:
            // [[1,[[lat,lon],…]], …]
            int open = p.skip();
            if (open == ']' || open == -1) break;   // roads-Array endet
            if (open != '[') throw new IllegalStateException("roads element starts with '"
                    + (char) open + "'");
            int cls = p.number();
            if (cls == Pull.END) break;
            p.expect('[');                       // Punktliste beginnt
            double[] buf = new double[64];
            int n = 0;
            while (true) {
                int ch = p.skip();
                if (ch == ']' || ch == -1) break;   // Punktliste endet
                if (ch != '[') throw new IllegalStateException("point starts with '"
                        + (char) ch + "'");
                double lat = p.coord();
                p.expect(',');
                double lon = p.coord();
                p.expect(']');                       // Punkt endet
                if (n + 2 > buf.length) {
                    double[] bigger = new double[buf.length * 2];
                    System.arraycopy(buf, 0, bigger, 0, n);
                    buf = bigger;
                }
                buf[n++] = lat;
                buf[n++] = lon;
                int sep = p.skip();                  // Komma oder Ende der Liste
                if (sep == ']' || sep == -1) break;
            }
            p.expect(']');                       // Element endet (Punktliste schon gelesen)
            if (n >= 4) {
                double[] out = new double[n];
                System.arraycopy(buf, 0, out, 0, n);
                sink.road(cls, out);
                count++;
            }
            int sep = p.skip();
            if (sep == ']' || sep == -1) break;  // roads-Array endet
            if (sep != ',') break;
            if (p.peek() == ']') break;
        }
        return count;
    }

    /** Zeichenweiser Leser mit den Handgriffen, die der Parser braucht. */
    static final class Pull {
        static final int END = -1, NO = -999;
        private final InputStream in;
        private int peeked = -2;

        Pull(InputStream in) { this.in = in; }

        int peek() throws Exception {
            if (peeked == -2) peeked = in.read();
            return peeked;
        }

        int next() throws Exception {
            if (peeked != -2) { int v = peeked; peeked = -2; return v; }
            return in.read();
        }

        /** Nächstes Zeichen, das kein Leerraum ist. */
        int skip() throws Exception {
            int ch = next();
            while (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') ch = next();
            return ch;
        }

        void expect(char want) throws Exception {
            int ch = skip();
            if (ch != want) throw new IllegalStateException("expected '" + want + "' but got "
                    + (ch == -1 ? "EOF" : "'" + (char) ch + "'"));
        }

        /** Bis zum roads-Array vorlaufen: {@code "roads":[}. */
        boolean seekRoads() throws Exception {
            String needle = "\"roads\"";
            int idx = 0;
            int ch;
            while ((ch = next()) != -1) {
                if (ch == needle.charAt(idx)) {
                    if (++idx == needle.length()) {
                        if (skip() != ':') return false;
                        return skip() == '[';
                    }
                } else {
                    idx = (ch == '"') ? 1 : 0;
                }
            }
            return false;
        }

        /** Ganzzahl (Straßenklasse); das folgende Komma wird verbraucht. */
        int number() throws Exception {
            int ch = skip();
            if (ch == ']' || ch == -1) return END;
            StringBuilder b = new StringBuilder(4);
            while (ch >= '0' && ch <= '9') {
                b.append((char) ch);
                ch = next();
            }
            if (ch != ',') return END;
            return b.length() == 0 ? END : Integer.parseInt(b.toString());
        }

        /** Koordinate; NO am Listenende. */
        double coord() throws Exception {
            int ch = skip();
            if (ch == ']' || ch == -1) return NO;
            StringBuilder b = new StringBuilder(16);
            while (ch == '-' || ch == '+' || (ch >= '0' && ch <= '9') || ch == '.' || ch == 'e' || ch == 'E') {
                b.append((char) ch);
                ch = next();
            }
            if (ch >= 0) peeked = ch;
            return b.length() == 0 ? NO : Double.parseDouble(b.toString());
        }
    }
}
