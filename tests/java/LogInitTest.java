package de.ggvalueinc.thru;

import android.content.Context;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Prüft, dass der Protokollpfad nach init() in einem frischen Prozess steht. */
public class LogInitTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("log-init-");
        Context ctx = new Context(dir.toFile());
        Log.init(ctx);
        Log.w("TEST", "erste Zeile");
        Path log = dir.resolve("timeline.log");
        boolean ok = Files.exists(log)
                && new String(Files.readAllBytes(log), StandardCharsets.UTF_8).contains("TEST  erste Zeile");
        System.out.println((ok ? "OK   " : "FAIL ") + "Log.init writes to app files dir  " + log);
        if (!ok) System.exit(1);
        System.out.println("ALL OK");
    }
}