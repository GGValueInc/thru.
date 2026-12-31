package de.ggvalueinc.thru;

import java.util.List;

/**
 * Ordnet einen Abschnitt einer Fortbewegungsart zu — über einen Profilvergleich.
 *
 * <p>Der Unterschied zu einer Regelkaskade: Alle Merkmale werden gleichzeitig gemessen und
 * bilden einen Vektor. Für jede Art liegt ein Profil vor — der typische Bereich dieses
 * Vektors mit einer Streuung. Der Abschnitt bekommt die Art, deren Profil die kleinste
 * gewichtete Abweichung hat. Ein einzelnes unzuverlässiges Merkmal kann dadurch von den
 * anderen überstimmt werden; bei einer Kaskade gewinnt immer die erste Regel.</p>
 *
 * <p>Die Profilwerte stammen aus der Literatur (Geschwindigkeitsbänder, Schrittfrequenzen)
 * und aus der Physik der Fortbewegung (Trittfrequenz 60 bis 100 Umdrehungen pro Minute sind
 * 1 bis 1,7 Hz, Gehen 90 bis 150 Schritte pro Minute sind 1,5 bis 2,5 Hz). Sie sind als
 * Startwerte gedacht, nicht als Messergebnis.</p>
 */
public final class Profiles {

    private Profiles() { }

    /** Die Merkmale eines Abschnitts. Alle Werte in ihren natürlichen Einheiten. */
    public static class F {
        public double vMed;      // mittlere Geschwindigkeit in m/s
        public double vP95;      // 95-%-Perzentil der Geschwindigkeit in m/s
        public double stillShare; // Anteil der Messpunkte unter 0,8 m/s (0..1)
        public double cadMean;   // Schritte pro Minute im Mittel
        public double cadReg;    // Regelmäßigkeit der Schrittfolge (0..1)
        public double accVar;    // Streuung des Beschleunigungsbetrags in m/s²
        public double accFreq;   // dominante Frequenz der Beschleunigung in Hz
        public double gyrVar;    // Streuung der Drehrate in rad/s
        public double gyrFreq;   // dominante Frequenz der Drehrate in Hz
        public double gyrAxis;   // Anteil der stärksten Achse an der Drehung (0..1)
        public double durMin;    // Dauer in Minuten
    }

    /** Ergebnis des Vergleichs: die Art und wie sicher sie ist. */
    public static class R {
        public String mode;
        public double conf;      // 0..1
        /** Zweitbeste Art — damit die Oberfläche "Rad oder Fahrzeug" zeigen kann. */
        public String second;
        /** Abstand zum besten und zum zweitbesten Profil (für die Kalibrierung). */
        public double bestDist, secondDist;
    }

    /** Merkmalsreihenfolge und die Spanne, über die auf 0..1 normiert wird. */
    private static final double[] SPAN = {15, 20, 1, 180, 1, 3, 25, 2, 5, 1, 30};

    /**
     * Profile: je Art ein Mittelwert und eine Streuung pro Merkmal, dazu ein Gewicht.
     * Ein Gewicht von 0 heißt: Dieses Merkmal wird für diese Art nicht befragt — etwa die
     * Schrittrate beim Fahrzeug, weil sie dort nur Fehlschritte liefert.
     *
     * Reihenfolge der Spalten: vMed, vP95, stillShare, cadMean, cadReg, accVar, accFreq,
     * gyrVar, gyrFreq, gyrAxis, durMin
     */
    private static final String[] NAMES = {"still", "walk", "run", "cycle", "drive"};

    private static final double[][] MEAN = {
        // still
        {0.05, 0.10, 0.95,   0,    0, 0.02, 0.0, 0.01, 0.0, 0.30, 8},
        // walk: langsam, regelmäßige Schritte um 2 Hz, deutliches vertikales Wippen
        {1.2,  2.0,  0.15, 105, 0.85, 1.20, 2.0, 0.50, 2.0, 0.40, 6},
        // run: schneller, höhere Kadenz, stärkere Ausschläge
        {3.0,  4.5,  0.05, 155, 0.85, 2.50, 2.6, 0.80, 2.6, 0.40, 5},
        // cycle: mittleres Tempo, gleichmäßig, Trittfrequenz um 1,2 Hz um die Längsachse
        {4.5,  7.0,  0.25,   0,    0, 0.50, 0.3, 0.35, 1.2, 0.80, 10},
        // drive: schneller, stotternd, Motorvibration hochfrequent, Drehung nur in Kurven
        {11.0, 17.0, 0.30,   0,    0, 0.35, 8.0, 0.15, 0.25, 0.40, 8},
    };

    private static final double[][] SD = {
        {0.10, 0.20, 0.10,   1,   0.05, 0.05, 0.10, 0.02, 0.10, 0.20, 6},
        {1.00, 1.20, 0.20,  30,   0.25, 0.80, 0.80, 0.40, 0.80, 0.25, 5},
        {1.50, 2.00, 0.15,  30,   0.25, 1.20, 0.90, 0.50, 0.90, 0.25, 4},
        {2.00, 2.50, 0.25,   1,   0.05, 0.60, 0.40, 0.35, 0.60, 0.20, 8},
        {4.00, 5.00, 0.30,   1,   0.05, 0.45, 6.00, 0.25, 0.40, 0.25, 8},
    };

    private static final double[][] WEIGHT = {
        // still: Geschwindigkeit und Stillstandsanteil tragen, alles andere kaum
        {1.0, 0.6, 1.4, 0.3, 0.3, 0.6, 0.2, 0.4, 0.2, 0.2, 0.2},
        // walk: Schritte sind das stärkste Merkmal, Tempo bestätigt
        {1.0, 0.8, 0.6, 1.6, 1.3, 1.0, 1.2, 0.7, 1.0, 0.3, 0.2},
        // run: wie walk, aber Tempo und Amplitude zählen mehr
        {1.2, 0.9, 0.5, 1.6, 1.3, 1.3, 1.2, 0.9, 1.0, 0.3, 0.2},
        // cycle: Gyro-Achse und Trittfrequenz sind die Zeugen, Tempo bestätigt
        {1.2, 1.0, 0.5, 0.3, 0.3, 0.8, 0.8, 1.2, 1.5, 1.6, 0.3},
        // drive: Tempo und hohe Frequenz tragen, Schritte werden nicht befragt
        {1.6, 1.4, 0.8, 0.1, 0.1, 0.6, 1.4, 0.7, 0.8, 0.4, 0.3},
    };

    /**
     * Highest believable frequency in Hz. Steps stay below 5 Hz, and the service asks for a
     * reading every 60 ms, which cannot show more than 8.3 Hz. Anything above comes from
     * readings delivered in one batch and stamped on arrival: the measuring window shrinks,
     * down to a millisecond, and the frequency grows, up to 39,500 Hz.
     */
    static final double MAX_HZ = 8.5;

    /**
     * Below this median speed (6.5 km/h) nobody runs; people change from walking to running
     * at about 2 m/s. Without it a brisk walk with the phone in a pocket passes for a run.
     */
    static final double MIN_RUN_SPD = 1.8;

    private static double[] norm(F f) {
        return new double[]{
            f.vMed / SPAN[0], f.vP95 / SPAN[1], f.stillShare / SPAN[2],
            f.cadMean / SPAN[3], f.cadReg / SPAN[4],
            f.accVar / SPAN[5], f.accFreq / SPAN[6],
            f.gyrVar / SPAN[7], f.gyrFreq / SPAN[8], f.gyrAxis / SPAN[9],
            f.durMin / SPAN[10],
        };
    }

    /**
     * Vergleicht den Merkmalsvektor mit allen Profilen und liefert die beste Art samt
     * Konfidenz. Die Konfidenz ist der relative Vorsprung vor der zweitbesten Art: Ist der
     * Abstand groß, ist die Entscheidung sicher; liegt die zweite Art fast gleichauf,
     * fällt die Konfidenz und die Oberfläche kann das ehrlich anzeigen.
     */
    public static R rate(F f) {
        return rate(f, false);
    }

    /** @param ridden no steps carried this section ({@link Rides}): only bike or vehicle */
    static R rate(F f, boolean ridden) {
        double[] x = norm(f);
        double best = Double.MAX_VALUE, second = Double.MAX_VALUE;
        int bestI = -1, secondI = -1;
        for (int p = 0; p < NAMES.length; p++) {
            if (ridden && !Seg.CYCLE.equals(NAMES[p]) && !Seg.DRIVE.equals(NAMES[p])) continue;
            if (Seg.RUN.equals(NAMES[p]) && f.vMed < MIN_RUN_SPD) continue;
            double d = 0;
            for (int i = 0; i < x.length; i++) {
                if (WEIGHT[p][i] <= 0 || Double.isNaN(x[i])) continue;   // NaN: not measured
                double z = (x[i] - MEAN[p][i] / SPAN[i]) / (SD[p][i] / SPAN[i]);
                d += WEIGHT[p][i] * z * z;
            }
            d /= x.length;
            if (d < best) { second = best; secondI = bestI; best = d; bestI = p; }
            else if (d < second) { second = d; secondI = p; }
        }
        R r = new R();
        r.mode = bestI < 0 ? Seg.UNKNOWN : NAMES[bestI];
        r.bestDist = best;
        r.secondDist = second;
        r.second = secondI < 0 ? null : NAMES[secondI];
        // Vorsprung gegenüber der zweitbesten Art, gedämpft. Zwei fast gleiche Abstände
        // ergeben eine niedrige Konfidenz, ein klarer Abstand eine hohe.
        if (second <= 0 || best <= 0) {
            r.conf = best <= 0 ? 1.0 : 0.0;
        } else {
            // Die Konfidenz hat zwei Anteile. Der Vorsprung sagt, wie deutlich die beste
            // Art vor der zweitbesten liegt; der absolute Abstand sagt, wie gut ueberhaupt
            // ein Profil passt. Ein Abschnitt, der zu keinem Profil gehoert, bekommt damit
            // eine niedrige Konfidenz, auch wenn der Vorsprung gross ist.
            double gap = (second - best) / second;
            double sig = 1.0 / (1.0 + Math.exp(-(gap * 6.0 - 3.0)));
            double fit = Math.exp(-best / 2.0);
            r.conf = Math.max(0.0, Math.min(1.0, sig * fit));
        }
        // Ein Abschnitt unter einer Minute kann keine belastbare Art tragen.
        if (f.durMin < 1.0) r.conf = Math.min(r.conf, 0.35);
        return r;
    }

    /** Merkmale eines Abschnitts aus den Messpunkten rechnen. */
    public static F features(List<Seg.P> ps) {
        F f = new F();
        int n = ps.size();
        if (n == 0) return f;
        double[] v = new double[n];
        int still = 0, steps = 0, cadN = 0, gyroN = 0, accN = 0, gyroFreqN = 0, accFreqN = 0;
        double cadSum = 0, gyroSum = 0, accSum = 0, accFreqSum = 0, gyroFreqSum = 0, axisSum = 0;
        long first = ps.get(0).ts, last = ps.get(ps.size() - 1).ts;
        for (int i = 0; i < n; i++) {
            Seg.P p = ps.get(i);
            v[i] = p.spd;
            if (p.spd < 0.8) still++;
            if (p.cad > 0) { cadSum += p.cad; cadN++; }
            // Both windows are stamped on arrival, so one broken frequency discredits both.
            boolean hz = p.gfr <= MAX_HZ && p.afr <= MAX_HZ;
            if (p.gyr > 0) {
                gyroSum += p.gyr; axisSum += p.gax; gyroN++;
                if (hz) { gyroFreqSum += p.gfr; gyroFreqN++; }
            }
            if (p.mot > 0) {
                accSum += p.mot; accN++;
                if (hz) { accFreqSum += p.afr; accFreqN++; }
            }
        }
        java.util.Arrays.sort(v);
        f.vMed = v[n / 2];
        f.vP95 = v[Math.max(0, (int) Math.min(n - 1, Math.round(n * 0.95) - 1))];
        f.stillShare = (double) still / n;
        // A rate of 0 is a measurement too: without the zeros the last steps before
        // boarding stood for the whole ride.
        f.cadMean = cadSum / n;
        f.accVar = accN == 0 ? 0 : accSum / accN;
        // Readings, but no believable frequency among them: unknown, which is not 0 Hz.
        f.accFreq = accN == 0 ? 0 : accFreqN == 0 ? Double.NaN : accFreqSum / accFreqN;
        f.gyrVar = gyroN == 0 ? 0 : gyroSum / gyroN;
        f.gyrFreq = gyroN == 0 ? 0 : gyroFreqN == 0 ? Double.NaN : gyroFreqSum / gyroFreqN;
        f.gyrAxis = gyroN == 0 ? 0 : axisSum / gyroN;
        f.durMin = Math.max(0, last - first) / 60000.0;
        // Too few points with steps to judge the beat: unknown, not irregular.
        f.cadReg = cadN > 0 && cadN < 8 ? Double.NaN : regularity(ps, cadN);
        return f;
    }

    /**
     * Regelmäßigkeit der Schrittfolge: Der Kehrwert der Streuung der Abstände zwischen zwei
     * Schritten, bezogen auf den mittleren Abstand. Echte Schritte kommen im Takt, die
     * Fehlschritte im Fahrzeug unregelmäßig — deshalb ist dieses Merkmal der Filter, der
     * eine Schrittzahl erst glaubwürdig macht.
     */
    public static double regularity(List<Seg.P> ps, int cadN) {
        if (cadN < 8) return 0;
        // Aus der Schrittrate je Punkt lässt sich die Streuung der Rate abschätzen: gleich
        // bleibende Werte bedeuten einen gleichmäßigen Takt.
        double[] c = new double[cadN];
        int k = 0;
        for (Seg.P p : ps) if (p.cad > 0 && k < c.length) c[k++] = p.cad;
        double m = 0;
        for (double x : c) m += x;
        m /= c.length;
        if (m <= 1) return 0;
        double sq = 0;
        for (double x : c) { double d = x - m; sq += d * d; }
        double sd = Math.sqrt(sq / c.length);
        double cv = sd / m;                       // Variationskoeffizient
        return Math.max(0, Math.min(1, 1.0 - cv * 3.0));
    }
}
