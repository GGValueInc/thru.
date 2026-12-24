package android.content;

import java.io.File;

/** Kleiner Test-Stub: nur die Pfade, die Tiles und Log verwenden. */
public class Context {
    private final File dir;

    public Context(File dir) { this.dir = dir; }

    public File getDatabasePath(String name) { return new File(dir, name); }

    public File getFilesDir() { return dir; }

    public Context getApplicationContext() { return this; }
}