package android.app;

import android.content.Context;

import java.io.File;

/** Test-Stub, damit App.java auch ohne Android-SDK geprüft werden kann. */
public class Application extends Context {
    public Application() { super(new File(".")); }

    public void onCreate() { }
}