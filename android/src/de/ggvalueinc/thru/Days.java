package de.ggvalueinc.thru;

import java.util.Calendar;

/**
 * Tagesgrenzen über den Kalender statt über 24 Stunden (14.12.).
 *
 * An der Zeitumstellung hat ein Tag 23 oder 25 Stunden. Wer mit
 * `start + 86_400_000` rechnet, verliert die letzte Stunde oder hängt eine
 * Stunde des Folgetags an — bei Korrekturen, Schrittfenstern und Exporten.
 */
public final class Days {

    private Days() { }

    /** Nächstes lokales Mitternachts-Intervall nach `startMs`. */
    public static long next(long startMs) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(startMs);
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }
}
