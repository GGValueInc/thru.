package de.ggvalueinc.thru;

import java.util.ArrayList;
import java.util.List;

/**
 * Einordnung der Fortbewegung ohne Google: reine Rechnung auf Geschwindigkeit,
 * Schrittfrequenz und Körperbewegung. Keine Android-Abhängigkeit, damit prüfbar.
 *
 * <p>Seit 0.16 gilt: grobe Ortungen (WLAN-Zelle, Funkloch) werden nicht mehr
 * weggeworfen. Sie taugen nicht für Strecke und Tempo, aber sie tragen den
 * Aufenthalt — und ohne sie fiel jeder Besuch in einem Haus mit schlechtem
 * Empfang komplett aus der Timeline (Review N1/N2).</p>
 */
public class Seg {

    public static final String STILL = "still";
    public static final String WALK = "walk";
    public static final String RUN = "run";
    public static final String CYCLE = "cycle";
    public static final String DRIVE = "drive";
    /** A ride between two stations with a common line, see {@link Rides}. */
    public static final String TRANSIT = "transit";
    public static final String UNKNOWN = "unknown";

    /** Ab dieser Genauigkeit ist ein Punkt zu grob für Strecke und Tempo. */
    public static final double COARSE_ACC = 80;
    /** How well the centre of a stay is known when the track leaves it, in metres. */
    private static final double STAY_ACC = 8;
    /** Aufenthalt: Radius und Mindestdauer stehen in {@link Stays}. */
    public static final long MIN_STAY_MS = Stays.MIN_STAY_MS;
    /** Lücke, über die hinweg zwei Wege derselben Art ein Zug bleiben (Funkloch). */
    public static final long JOIN_GAP_MS = 30 * 60 * 1000L;
    /** Fremdabschnitt bis zu dieser Dauer wird zwischen zwei gleichen Wegen überbrückt. */
    public static final long BRIDGE_MS = 3 * 60 * 1000L;

    /** Ein Messpunkt, wie er in der Datenbank liegt. */
    public static class P {
        public long ts;          // Millisekunden
        public double lat, lon;
        public double acc;       // Genauigkeit in Metern, 0 wenn unbekannt
        public double spd;       // Geschwindigkeit in m/s, 0 wenn unbekannt
        public int cad;          // Schritte pro Minute im letzten Fenster
        public double mot;       // Bewegungsmaß aus dem Beschleunigungssensor
        public double gyr;       // Streuung der Drehrate in rad/s (Gyroskop)
        public double gfr;       // dominante Drehfrequenz in Hz
        public double gax;       // Anteil der stärksten Achse an der Drehung (0..1)
        public double afr;       // dominante Frequenz der Beschleunigung in Hz
        public String mode;
        /** {@link Seg#build} computed spd from the distance; the device reported none. */
        public boolean spdComputed;
    }

    /** Ein Abschnitt des Tages. */
    public static class S {
        public long start, end;
        public String mode;
        /** Metres along the smoothed line ({@link Seg#drawable}), not between recorded points. */
        public double dist;
        public int n;
        /** Wie sicher die Art ist (0..1) — aus dem Abstand zum zweitbesten Profil. */
        public double conf;
        /** Zweitbeste Art, damit die Oberflaeche "Rad oder Fahrzeug" zeigen kann. */
        public String second;
        /** Means of transport and line of a transit ride, "Subway U3", or null. Never stored. */
        public String line;
        /** Where that ride starts and ends, or null. Never stored. */
        public Stations.Hit from, to;
        /** Found by {@link Rides}: one piece, never folded into a neighbour. */
        boolean ride;

        public long durMs() { return end - start; }
    }

    /** Strecke, die über eine Abschnittsgrenze hinweg überbrückt wurde (Meter). */
    public static double bridged = 0;
    /** Strecke, die als unplausibel verworfen wurde (Meter). */
    public static double skipped = 0;

    private static final double EARTH = 6371000.0;

    public static double dist(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** Geschwindigkeit zwischen zwei Punkten, in m/s; 0 bei unbrauchbarem Zeitabstand. */
    public static double speedBetween(P a, P b) {
        long dt = b.ts - a.ts;
        if (dt <= 0) return 0;
        return dist(a.lat, a.lon, b.lat, b.lon) / (dt / 1000.0);
    }

    /**
     * Points for the map line: a stay collapses to its centre, everything else runs
     * through {@link TrackSmoother}, so location noise is not drawn as a route. The
     * recorded points are not changed.
     * Also cleans up days recorded before {@link FixFilter} existed.
     */
    public static List<P> drawable(List<P> pts) {
        List<Stays.Stay> stays = Stays.detect(pts);
        List<P> out = new ArrayList<>();
        TrackSmoother smoother = new TrackSmoother();
        int si = 0, drawn = -1;
        for (P p : pts) {
            while (si < stays.size() && stays.get(si).end < p.ts) si++;
            if (si < stays.size() && stays.get(si).contains(p.ts)) {
                Stays.Stay s = stays.get(si);
                smoother.anchor(p.ts, s.lat, s.lon, STAY_ACC);
                if (drawn == si) continue;
                drawn = si;
                P c = new P();
                c.ts = p.ts;
                c.lat = s.lat;
                c.lon = s.lon;
                out.add(c);
            } else if (p.acc <= COARSE_ACC) {
                P q = smoother.offer(p);
                if (q != null) out.add(q);
            }
        }
        return out;
    }

    /**
     * Where a correction ends. The last gap of a day is shown until midnight, but only what is
     * recorded so far can be corrected; the day may go on. If nothing is recorded in the range,
     * one millisecond remains: a mark for the gap that starts there, see {@link #marksGap}.
     *
     * @param last time of the last point of the day, 0 without points
     */
    public static long fixEnd(long start, long end, long last) {
        return Math.min(end, Math.max(last, start + 1));
    }

    /** True for a correction that belongs to a gap only and never to a recorded section. */
    public static boolean marksGap(long start, long end) {
        return end - start <= 1;
    }

    /**
     * Mode set by hand for the time without GPS between two drawn points, or null.
     * Such a gap has no segment, so a correction never reaches it through the segments.
     * It counts only if it covers at least half of the longest silence in the stretch.
     *
     * @param segs  segments of the day, sorted by time
     * @param fixes corrections as {start, end, mode, …}
     */
    public static String gapMode(List<S> segs, List<String[]> fixes, long from, long to) {
        if (fixes.isEmpty()) return null;
        long lo = 0, hi = 0;
        for (int i = 1; i < segs.size(); i++) {
            long a = segs.get(i - 1).end, b = segs.get(i).start;
            if (a >= from && b <= to && b - a > hi - lo) { lo = a; hi = b; }
        }
        if (hi <= lo) return null;
        for (String[] f : fixes) {
            long fs = Long.parseLong(f[0]), fe = Long.parseLong(f[1]);
            if (marksGap(fs, fe) && fs >= lo && fs < hi) return f[2];
            long covered = Math.min(hi, fe) - Math.max(lo, fs);
            if (covered * 2 >= hi - lo) return f[2];
        }
        return null;
    }

    /** Ordnet einen einzelnen Punkt einer Fortbewegungsart zu. */
    public static String classify(double speed, int cad, double mot) {
        if (speed < 0.6 && cad < 25 && mot < 0.35) return STILL;
        if (cad >= 150) return RUN;
        if (cad >= 55) return WALK;
        if (speed >= 7.5) return DRIVE;
        if (speed >= 1.8) return CYCLE;
        if (speed < 0.6) return STILL;
        return UNKNOWN;
    }

    /**
     * Korrigiert die Art eines ganzen Abschnitts anhand seines Geschwindigkeitsprofils.
     *
     * <p>Die Punkt-für-Punkt-Entscheidung irrt bei Fahrten: im Stop-and-go pendelt die
     * Geschwindigkeit zwischen 5 und 8 m/s, die Mehrheit landet dann bei „Rad", obwohl die
     * Spitze 46 km/h erreicht. Ein Rad fährt im Mittel 3 bis 8 m/s und überschreitet 12 m/s
     * praktisch nie; ein Fahrzeug in der Stadt liegt im 90-Prozent-Wert über 8 m/s.</p>
     */

    /**
     * Bestimmt die Art jedes Abschnitts ueber den Profilvergleich und traegt Konfidenz und
     * zweitbeste Art ein. Die Punkte liegen zeitlich sortiert vor, deshalb laeuft ein
     * Zeiger einmal durch — kein Suchen je Abschnitt.
     */
    private static void applyProfiles(List<S> segs, List<P> pts) {
        if (segs.isEmpty() || pts.isEmpty()) return;
        int i = 0;
        for (S s : segs) {
            if (s.ride) continue;       // already rated on its own points
            while (i < pts.size() && pts.get(i).ts < s.start) i++;
            int from = i;
            while (i < pts.size() && pts.get(i).ts <= s.end) i++;
            List<P> slice = pts.subList(from, i);
            if (slice.isEmpty()) {
                s.conf = 0;
                s.second = null;
                continue;
            }
            Profiles.F f = Profiles.features(slice);
            Profiles.R r = Profiles.rate(f);
            // Ein Aufenthalt bleibt ein Aufenthalt: Dort gibt es keinen Weg, und die
            // Bewegungssensoren sagen nur, dass das Geraet liegt.
            if (STILL.equals(s.mode) && f.stillShare > 0.8 && r.conf < 0.5) {
                s.conf = Math.max(r.conf, 0.5);
                s.second = null;
                continue;
            }
            s.mode = r.mode;
            s.conf = r.conf;
            s.second = r.second;
            if (r.mode == null) s.mode = UNKNOWN;
        }
    }

    /** One section for a whole ride. The point it departs from still belongs to the stay. */
    private static S rideSection(Rides.Ride r, List<P> pts) {
        S s = new S();
        s.ride = true;
        s.start = pts.get(r.first - 1).ts;
        s.end = pts.get(r.last).ts;
        s.n = r.last - r.first + 1;
        Profiles.R p = Profiles.rate(Profiles.features(pts.subList(r.first, r.last + 1)), true);
        s.mode = p.mode;
        s.conf = p.conf;
        s.second = p.second;
        // A bike ride may well start and end at a bus stop; a clear one stays a bike ride.
        if (r.line != null && !(CYCLE.equals(p.mode) && p.conf >= 0.5)) {
            s.second = p.mode;
            s.mode = TRANSIT;
            // Rule of thumb, not a measured rate: 0.9 at both platforms, 0.5 at the limit.
            // Never close to 1, because a car can stop at a station as well.
            s.conf = 0.9 - 0.2 * r.off;
            s.line = r.line;
            s.from = r.stations[0];
            s.to = r.stations[1];
        }
        return s;
    }

    private static void refineModes(List<S> segs, List<P> pts) {
        for (S s : segs) {
            if (STILL.equals(s.mode) || WALK.equals(s.mode) || RUN.equals(s.mode)) continue;
            List<Double> v = new ArrayList<>();
            double max = 0;
            for (P p : pts) {
                if (p.ts < s.start || p.ts > s.end) continue;
                if (p.spd > 0.2) { v.add(p.spd); if (p.spd > max) max = p.spd; }
            }
            if (v.size() < 3) continue;
            java.util.Collections.sort(v);
            double p90 = v.get(Math.min(v.size() - 1, (int) Math.ceil(v.size() * 0.9) - 1));
            if (CYCLE.equals(s.mode) && (p90 >= 8.0 || max >= 12.0)) {
                s.mode = DRIVE;
            } else if (DRIVE.equals(s.mode) && p90 <= 4.0 && max < 8.0) {
                s.mode = CYCLE;
            }
        }
    }

    /**
     * Baut aus Rohpunkten die Abschnitte eines Tages. Where a section starts and what kind
     * it is comes from the recorded points; its distance is measured along the smoothed line,
     * so the kilometres match what the map shows.
     */
    public static List<S> build(List<P> raw) {
        return build(raw, Stations.current());
    }

    static List<S> build(List<P> raw, Stations stations) {
        bridged = 0;
        skipped = 0;
        // 1. Dubletten und Sprünge raus. Grobe Punkte bleiben vorerst: drinnen sind sie
        //    oft die einzigen, und für „noch am selben Ort" reichen sie (Review N1).
        List<P> base = new ArrayList<>();
        P prevBase = null;
        for (P p : raw) {
            if (p == null || p.ts <= 0) continue;
            if (prevBase != null && p.ts - prevBase.ts < 500) continue;       // Dubletten
            if (prevBase != null && p.acc <= COARSE_ACC && prevBase.acc <= COARSE_ACC
                    && speedBetween(prevBase, p) > 70 && p.ts - prevBase.ts <= 120000) {
                continue;  // in zwei Minuten quer durch den Landkreis: Ausreißer
            }              // bei langer Lücke ist hohe Geschwindigkeit dagegen normal
            base.add(p);
            prevBase = p;
        }

        // 2. Aufenthalte über den Radius (Feature 1): was beieinander bleibt, steht —
        //    egal wie die Ortung zappelt und ob sie eine Geschwindigkeit liefert.
        List<Stays.Stay> stays = Stays.detect(base);
        List<P> line = drawable(base);

        // 3. Punkte außerhalb der Aufenthalte nach Tempo/Schritten einordnen. Grobe
        //    Punkte unterwegs fliegen jetzt raus: für Strecke und Tempo taugen sie nicht.
        List<P> pts = new ArrayList<>();
        List<Boolean> inStay = new ArrayList<>();
        P prevKept = null;
        int si = 0;
        for (P p : base) {
            while (si < stays.size() && stays.get(si).end < p.ts) si++;
            boolean stay = si < stays.size() && stays.get(si).contains(p.ts);
            if (!stay && p.acc > COARSE_ACC) continue;
            if (stay) {
                p.mode = STILL;
                p.spd = 0;
            } else {
                double geo = 0;
                if (prevKept != null && prevKept.ts < p.ts) {
                    geo = prevKept.acc > COARSE_ACC ? 0 : speedBetween(prevKept, p);
                }
                double sp = p.spd > 0 && p.spd < 70 ? p.spd : geo;
                p.spdComputed |= sp != p.spd;
                p.spd = sp;
                p.mode = classify(sp, p.cad, p.mot);
            }
            pts.add(p);
            inStay.add(stay);
            prevKept = p;
        }
        if (pts.size() < 2) return new ArrayList<>();

        // Rides first: they are one section each, whatever the single points look like.
        S[] rideOf = new S[pts.size()];
        for (Rides.Ride r : Rides.find(pts, inStay, stations)) {
            S s = rideSection(r, pts);
            for (int i = r.first; i <= r.last; i++) rideOf[i] = s;
        }

        // Mehrheitsfilter über fünf Punkte gegen Flackern an Schwellen
        String[] smooth = new String[pts.size()];
        for (int i = 0; i < pts.size(); i++) {
            if (inStay.get(i)) { smooth[i] = STILL; continue; }
            int from = Math.max(0, i - 2), to = Math.min(pts.size() - 1, i + 2);
            while (from < i && (inStay.get(from) || rideOf[from] != null)) from++;
            while (to > i && (inStay.get(to) || rideOf[to] != null)) to--;
            String best = pts.get(i).mode;
            int bestCount = -1;
            for (int j = from; j <= to; j++) {
                int c = 0;
                for (int k = from; k <= to; k++) if (pts.get(k).mode.equals(pts.get(j).mode)) c++;
                if (c > bestCount) { bestCount = c; best = pts.get(j).mode; }
            }
            smooth[i] = best;
        }
        for (int i = 0; i < pts.size(); i++) pts.get(i).mode = smooth[i];

        List<S> out = new ArrayList<>();
        S cur = null;
        P prev = null;        // Vorgänger innerhalb des Abschnitts
        P prevAny = null;     // Vorgänger über Abschnittsgrenzen hinweg
        int li = 0;           // next point of the smoothed line
        for (int pi = 0; pi < pts.size(); pi++) {
            P p = pts.get(pi);
            double step = 0;  // how far the smoothed line moved on up to this point
            for (; li < line.size() && line.get(li).ts <= p.ts; li++) {
                if (li == 0) continue;
                P a = line.get(li - 1), b = line.get(li);
                step += dist(a.lat, a.lon, b.lat, b.lon);
            }
            S ride = rideOf[pi];
            if (ride != null) {
                if (cur != ride) out.add(ride);
                ride.dist += step;
                cur = ride;
                prev = null;
                prevAny = p;
                if (!inStay.get(pi)) continue;
                step = 0;            // arrived: the stay begins with this very point
            }
            boolean join = cur != null && !cur.ride && cur.mode.equals(p.mode) && (p.ts - cur.end) <= 240000;
            if (!join) {
                cur = new S();
                cur.start = p.ts;
                cur.end = p.ts;
                cur.mode = p.mode;
                cur.dist = 0;
                cur.n = 0;
                out.add(cur);
                // Die Strecke bis hierher darf nicht verschwinden: ohne diesen Schritt
                // geht bei jedem Wechsel und jeder Lücke die halbe Fahrt verloren.
                if (prevAny != null) {
                    double d = dist(prevAny.lat, prevAny.lon, p.lat, p.lon);
                    double dt = (p.ts - prevAny.ts) / 1000.0;
                    double v = dt > 0 ? d / dt : 0;
                    if (dt > 60 && (dt > 900 || v > 45)) {
                        skipped += d;
                    } else {
                        // Der Schritt gehört zum vorigen Abschnitt, außer der war Stehen —
                        // sonst fehlt an jedem Wegende ein Stück. Das gilt auch über eine echte
                        // Lücke: die Strecke dazwischen ist gefahren worden, nicht verloren.
                        S before = out.get(out.size() - 2);
                        if (!STILL.equals(before.mode) && !before.ride) before.dist += step;
                        else cur.dist += step;
                        if (dt > 60) bridged += step;
                    }
                }
                prev = null;      // kein Sprung aus dem vorigen Abschnitt übernehmen
            }
            // Im Aufenthalt gibt es keine Strecke, nur Zittern der Ortung (Review N2): dort
            // steht die geglättete Linie. A short "still" on the way does count, or the walk
            // would lose that part.
            if (prev != null) cur.dist += step;
            cur.end = p.ts;
            cur.n++;
            prev = p;
            prevAny = p;
        }

        // Die Art wird nicht mehr von einer Regelkaskade bestimmt, sondern ueber einen
        // Profilvergleich aller Merkmale (Geschwindigkeit, Schritte, Beschleunigung,
        // Drehrate). Die Kaskade bleibt nur fuer die Segmentierung zustaendig: Sie
        // entscheidet, wo ein Abschnitt beginnt und endet.
        applyProfiles(out, pts);

        // Kurze Abschnitte (< 90 s) gehen im vorherigen auf, sie sind meist Fehlgriffe.
        // Rides are exempt: a hop of one stop is short and still a ride.
        List<S> merged = new ArrayList<>();
        for (int i = 0; i < out.size(); i++) {
            S s = out.get(i);
            if (!merged.isEmpty() && !s.ride && s.durMs() < 90000) {
                S last = merged.get(merged.size() - 1);
                S next = i + 1 < out.size() ? out.get(i + 1) : null;
                // Getting off is the start of the walk, not the end of the ride.
                if (last.ride && next != null && !next.ride && !STILL.equals(next.mode)
                        && next.start - s.end <= 240000) {
                    next.start = s.start;
                    next.dist += s.dist;
                    next.n += s.n;
                    continue;
                }
                last.end = s.end;
                last.dist += s.dist;
                last.n += s.n;
            } else {
                merged.add(s);
            }
        }
        // Rate the ways again with everything they absorbed; until here the mode and its
        // confidence came from a fragment. Stays keep theirs.
        List<S> ways = new ArrayList<>();
        for (S s : merged) if (!STILL.equals(s.mode)) ways.add(s);
        applyProfiles(ways, pts);
        return stillWithoutDistance(joinRuns(merged));
    }

    /**
     * Standing still covers no distance. What short pieces brought along goes to the way
     * before or after; between two stays it was location noise.
     */
    private static List<S> stillWithoutDistance(List<S> segs) {
        for (int i = 0; i < segs.size(); i++) {
            S s = segs.get(i);
            if (!STILL.equals(s.mode) || s.dist <= 0) continue;
            S before = i > 0 ? segs.get(i - 1) : null;
            S after = i + 1 < segs.size() ? segs.get(i + 1) : null;
            if (before != null && !STILL.equals(before.mode)) before.dist += s.dist;
            else if (after != null && !STILL.equals(after.mode)) after.dist += s.dist;
            else skipped += s.dist;
            s.dist = 0;
        }
        return segs;
    }

    /**
     * Fasst Wege derselben Art zu einem Zug zusammen, wenn kein echter Aufenthalt
     * dazwischen liegt (Flo 17.12.). Eine Autofahrt von 70 Kilometern kam vorher in
     * sechs Zeilen an, weil Funklöcher und einzelne Netzfixe die Kette zerschnitten
     * haben — zwischen den Stücken stand aber nie ein Ort, nur eine Lücke. Lücken bis
     * {@link #JOIN_GAP_MS} und kurze Fremdabschnitte (unter {@link #BRIDGE_MS}) werden
     * überbrückt; ein Aufenthalt ab drei Minuten trennt weiterhin.
     */
    private static List<S> joinRuns(List<S> in) {
        List<S> kept = new ArrayList<>();
        for (S s : in) {
            // Kurzer Nicht-Aufenthalt zwischen zwei gleichartigen Wegen: Brücke.
            if (kept.size() >= 2 && !s.ride && !STILL.equals(s.mode) && s.durMs() < BRIDGE_MS) {
                S before = kept.get(kept.size() - 1);
                S before2 = kept.get(kept.size() - 2);
                if (!STILL.equals(before.mode) && !before.ride && before.mode.equals(before2.mode)
                        && (s.start - before.end) <= JOIN_GAP_MS) {
                    S last = kept.get(kept.size() - 1);
                    last.end = s.end;
                    last.dist += s.dist;
                    last.n += s.n;
                    continue;
                }
            }
            if (!kept.isEmpty()) {
                S last = kept.get(kept.size() - 1);
                boolean sameMode = last.mode.equals(s.mode);
                boolean noStay = !STILL.equals(s.mode) && !STILL.equals(last.mode);
                // Another line is another ride.
                boolean sameLine = last.line == null ? s.line == null : last.line.equals(s.line);
                if (sameMode && noStay && sameLine
                        && (s.start - last.end) <= JOIN_GAP_MS) {
                    if (s.dist > last.dist) {       // the longer piece knows best
                        last.conf = s.conf;
                        last.second = s.second;
                    }
                    last.ride |= s.ride;
                    last.to = s.to;
                    last.end = s.end;
                    last.dist += s.dist;
                    last.n += s.n;
                    bridged += 0;
                    continue;
                }
            }
            kept.add(s);
        }
        return kept;
    }
}
