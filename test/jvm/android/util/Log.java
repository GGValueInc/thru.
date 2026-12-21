package android.util;

/** Test-Stub: schreibt die Log-Meldungen nach stderr, damit Tests sie sehen. */
public final class Log {
    public static int e(String tag, String msg, Throwable t) {
        System.err.println("E/" + tag + ": " + msg + " " + t);
        return 0;
    }

    public static int e(String tag, String msg) {
        System.err.println("E/" + tag + ": " + msg);
        return 0;
    }

    public static int w(String tag, String msg) {
        System.err.println("W/" + tag + ": " + msg);
        return 0;
    }
}