package de.ggvalueinc.thru;

import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Regressionstest für die Kachelkarte mit großen Paketen.
 *
 * <p>Zwei Fehler werden über die echte Tiles-Klasse geprüft:
 * 1. Eine lange Straße fehlte in den Kacheln ihres entfernten Endes, weil build()
 *    die Eintragung auf 3×3 Kacheln ab der Südwestecke kappte.
 * 2. roads() schnitt das Ergebnis mit einem nackten LIMIT in Indexreihenfolge ab.
 *    Viele Straßen in einer lexikografisch ersten Kachel verdrängten dadurch eine
 *    Straße in der Kachel am Tagesweg.
 */
public class TilesFixTest {

    static int fails;

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "OK   " : "FAIL ") + what + "  " + detail);
        if (!ok) fails++;
    }

    static File pack(Path dir, String name, String roadsJson) throws Exception {
        File f = dir.resolve(name + ".json").toFile();
        Files.write(f.toPath(), ("{\"roads\":" + roadsJson + "}").getBytes(StandardCharsets.UTF_8));
        return f;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("tiles-fix-");
        Context ctx = new Context(dir.toFile());
        Log.init(ctx);

        check("tile key", Tiles.tileOf(48.46, 12.36).equals("969_247"), Tiles.tileOf(48.46, 12.36));

        // 1. Lange Straße: 0,30° Breite, also 6×6 Kacheln. Nur die Bounding-Box,
        // nicht die Zwischenpunkte, entscheidet über die Eintragung.
        File longPack = pack(dir, "long",
                "[[7,[[48.0,12.0],[48.3,12.3]]]]");
        int built = Tiles.build(ctx, "long", longPack);
        check("long road indexed", built == 1, "roads=" + built);
        String far = Tiles.roads(ctx, "long", 48.295, 12.295, 48.305, 12.305, 50);
        check("long road present at far end",
                far.contains("[[7,[[") && far.contains("48.30000,12.30000"), far);

        // 2. Viele Straßen in der lexikografisch ersten Kachel (100_100), eine
        // Straße in Kachel 100_105, in der der Tagesweg liegt.
        StringBuilder roads = new StringBuilder("[");
        for (int i = 0; i < 200; i++) {
            if (i > 0) roads.append(',');
            roads.append("[1,[[5.001,5.001],[5.002,5.002]]]");
        }
        roads.append(",[9,[[5.001,5.251],[5.002,5.252]]]]");
        File biasPack = pack(dir, "bias", roads.toString());
        built = Tiles.build(ctx, "bias", biasPack);
        check("bias pack indexed", built == 201, "roads=" + built);
        String near = Tiles.roads(ctx, "bias", 4.99, 4.99, 5.02, 5.30, 50);
        check("center tile survives old LIMIT bias", near.contains("[9,[["), near);

        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILURES");
        if (fails != 0) System.exit(1);
    }
}