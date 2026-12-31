package de.ggvalueinc.thru;

import android.app.Application;

/**
 * Prozessweiter Einstieg.
 *
 * <p>Das Protokoll wurde bisher nur in Activity, Service und KeepAlive-Receiver
 * initialisiert. Startet Android den Prozess dagegen über den exportierten
 * ContentProvider (oder eine andere Komponente), blieb {@code Log.file} null und
 * jede Zeile wurde stumm verworfen. Die Application läuft vor jeder Komponente in
 * jedem Prozess und stellt den Log-Pfad deshalb immer bereit.
 */
public final class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Log.init(this);
        // Paketserver-Adresse: Build-Asset einmalig laden (Flo, 24.12.), sonst
        // bleibt der neutrale Platzhalter aus Fetcher.DEFAULT_BASE wirksam.
        Fetcher.loadServerFile(this);
        Stations.setSource(() -> Packs.stationLists(this));
    }
}