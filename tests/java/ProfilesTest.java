
import de.ggvalueinc.thru.Profiles;

public class ProfilesTest {
    static void t(String name, double vmed, double vp95, double still, double cad, double reg,
                  double accVar, double accFreq, double gyrVar, double gyrFreq, double axis,
                  double dur, String erwartet) {
        Profiles.F f = new Profiles.F();
        f.vMed = vmed; f.vP95 = vp95; f.stillShare = still;
        f.cadMean = cad; f.cadReg = reg;
        f.accVar = accVar; f.accFreq = accFreq;
        f.gyrVar = gyrVar; f.gyrFreq = gyrFreq; f.gyrAxis = axis;
        f.durMin = dur;
        Profiles.R r = Profiles.rate(f);
        boolean ok = erwartet.equals(r.mode);
        System.out.printf("%s  %-28s -> %-6s conf=%.2f zweit=%s%n",
            ok ? "OK  " : "FAIL", name, r.mode, r.conf, r.second);
        if (!ok) fehler++;
    }
    static int fehler = 0;

    public static void main(String[] a) {
        // 20 km/h = 5,6 m/s, Trittfrequenz 1,2 Hz um die Laengsachse, gleichmaessig
        t("Rad 20 km/h mit Tritt",  5.6, 6.5, 0.10, 0, 0, 0.5, 0.4, 0.35, 1.2, 0.85, 12, "cycle");
        // 20 km/h im Stau: Motorvibration, keine Tritte, Geschwindigkeit stottert
        t("Stau 20 km/h",           5.6, 8.5, 0.35, 0, 0, 0.4, 8.0, 0.12, 0.2, 0.4, 10, "drive");
        // 8 km/h = 2,2 m/s mit regelmaessigen Schritten bei 2 Hz
        t("Gehen 8 km/h",           2.2, 2.6, 0.10, 110, 0.9, 1.3, 2.0, 0.55, 2.0, 0.4, 8, "walk");
        // Stehen: nichts bewegt sich
        t("Stehen",                 0.04, 0.08, 0.95, 0, 0, 0.02, 0.0, 0.01, 0.0, 0.3, 10, "still");
        // 45 km/h = 12,5 m/s ohne Rhythmus
        t("Autobahn 45 km/h",      12.5, 16.0, 0.05, 0, 0, 0.35, 9.0, 0.10, 0.2, 0.4, 15, "drive");
        // Laufen: 13 km/h = 3,6 m/s, 150 Schritte
        t("Laufen 13 km/h",         3.6, 4.2, 0.05, 152, 0.9, 2.4, 2.6, 0.8, 2.6, 0.4, 6, "run");

        // Grauzone: 28 km/h mit schwachem, unregelmaessigem Tritt. Hier DARF die
        // Konfidenz nicht 1,0 sein, sonst taugt sie nichts als Ehrlichkeitsmass.
        Profiles.F g = new Profiles.F();
        g.vMed = 7.8; g.vP95 = 9.0; g.stillShare = 0.2;
        g.cadMean = 0; g.cadReg = 0; g.accVar = 0.45; g.accFreq = 4.0;
        g.gyrVar = 0.25; g.gyrFreq = 0.8; g.gyrAxis = 0.6; g.durMin = 9;
        Profiles.R gr = Profiles.rate(g);
        boolean unsicher = gr.conf < 0.75;
        System.out.printf("%s  %-28s -> %-6s conf=%.2f zweit=%s  (d1=%.2f d2=%.2f)%n",
            unsicher ? "OK  " : "FAIL", "Grauzone 28 km/h", gr.mode, gr.conf, gr.second,
            gr.bestDist, gr.secondDist);
        if (!unsicher) fehler++;
        System.out.println("    Erwartung: Konfidenz unter 0,75 — die App soll hier unsicher sein");

        System.out.println(fehler == 0 ? "ALLE FAELLE WIE ERWARTET" : fehler + " Abweichung(en)");
        System.exit(fehler == 0 ? 0 : 1);
    }
}
