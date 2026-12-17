package de.ggvalueinc.thru;

import android.content.Context;

/**
 * Schreibt unbehandelte Ausnahmen ins App-Log, bevor der Prozess endet.
 *
 * <p>Ohne diesen Haken sieht man bei einem Absturz nur, dass die App weg ist — im
 * Protokoll steht die letzte normale Zeile und sonst nichts. Besonders bei
 * Speicherfehlern (große Kartenpakete) ist die Frage „wie viel Heap war noch frei"
 * entscheidend, und die beantwortet nur der Absturz selbst.</p>
 */
public final class Crash {

    private static boolean installed = false;

    private Crash() { }

    public static void install(final Context ctx) {
        if (installed) return;
        installed = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                // Jeder Schritt einzeln abgesichert: bei einem Speicherfehler kann
                // selbst das Schreiben der Logzeile scheitern. Was geschrieben ist,
                // bleibt im Ringpuffer und geht mit dem nächsten Teilen mit.
                try {
                    Log.w("CRASH", t.getName() + " threw " + e.getClass().getName()
                            + (e.getMessage() == null ? "" : ": " + e.getMessage()));
                } catch (Throwable ignored) { }
                try {
                    Runtime r = Runtime.getRuntime();
                    Log.w("CRASH", "heap " + (r.totalMemory() - r.freeMemory()) / 1048576 + " MB used of "
                            + r.maxMemory() / 1048576 + " MB");
                } catch (Throwable ignored) { }
                try {
                    StackTraceElement[] st = e.getStackTrace();
                    for (int i = 0; i < Math.min(12, st.length); i++) {
                        Log.w("CRASH", "  at " + st[i]);
                    }
                    Throwable c = e.getCause();
                    if (c != null) {
                        Log.w("CRASH", "caused by " + c.getClass().getName() + ": " + c.getMessage());
                        StackTraceElement[] cs = c.getStackTrace();
                        for (int i = 0; i < Math.min(6, cs.length); i++) Log.w("CRASH", "  at " + cs[i]);
                    }
                } catch (Throwable ignored) { }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
        Log.w("CRASH", "handler installed");
    }
}
