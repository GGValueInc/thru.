package de.ggvalueinc.thru;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebChromeClient;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.MotionEvent;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

public class MainActivity extends Activity {

    private WebView web;
    private Db db;
    private Bridge bridge;
    private Journal journal;
    private SwipeRefreshLayout pullWrap;
    private MapController map;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.init(this);
        Crash.install(this);
        // Version mitschreiben: ohne sie laesst sich am Protokoll nicht ablesen, ob ein
        // gemeldeter Fehler aus der alten oder der bereits behobenen Fassung stammt.
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            Log.w("APP", "opened · version " + pi.versionName + " (" + pi.versionCode + ")");
        } catch (Exception e) {
            Log.w("APP", "opened");
        }
        // Nachtrag: Tage, an denen die App Messpunkte hat, aber noch keine Zeile in
        // health_days, werden einmal nachgezogen (Flo, 23.12.). Unabhaengig von der
        // Versionsabfrage: bis 24.12. lief der Block im catch-Unterkiefer und war
        // damit bei jeder normalen Ausfuehrung tot (Copilot-Scan 24.12., bestätigt).
        try {
            new Thread(() -> HealthDays.backfill(getApplicationContext(), (n, err) ->
                    Log.w("APP", "health backfill: " + n + " day(s)" + (err == null ? "" : " (" + err + ")"))
            ), "health-backfill").start();
        } catch (Exception ignored) { }
        db = new Db(this);

        web = new WebView(this);
        // Nur die Prüf-Variante (THRU_DEBUG_WEB=1 beim Build) gibt die WebView für chrome://inspect frei.
        if (DebugFlag.WEB) WebView.setWebContentsDebuggingEnabled(true);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient());
        web.setBackgroundColor(0);   // the map shows through the hole in the page
        web.addJavascriptInterface(bridge = new Bridge(this, db), "Android");
        web.addJavascriptInterface(journal = new Journal(this, web), "Journal");
        // Zug von oben (Flo 24.12.): Das WebView liegt im nativen SwipeRefreshLayout.
        // Ein abwärts gerichteter Zug am oberen Rand startet denselben Health-Abgleich
        // wie der Einstellungs-Knopf; der Spinner läuft, bis der Abgleich fertig ist.
        // A second finger is never a pull: the layout only follows one finger and would
        // read a pinch as one. Map gestures do not get here at all (MapStage).
        pullWrap = new SwipeRefreshLayout(this) {
            private boolean blocked;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) blocked = false;
                else if (action == MotionEvent.ACTION_POINTER_DOWN) blocked = true;
                return !blocked && super.onInterceptTouchEvent(ev);
            }
        };
        pullWrap.setColorSchemeColors(0xFF026EFF);
        // Volle Größe ist Pflicht: Ohne Parameter würde das WebView auf die
        // Kopfzeilenhöhe gedrückt (feste Elemente malen, der Fluss bleibt schwarz),
        // wie im Prüfstand 24.12. gegen 0.28.3 nachgewiesen.
        pullWrap.addView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pullWrap.setOnChildScrollUpCallback((parent, child) -> !bridge.listTop || journal.overlayOpen);
        pullWrap.setOnRefreshListener(this::startPullSync);
        map = new MapController(this);
        MapStage stage = new MapStage(this, map.view, pullWrap, map::refit);
        map.attach(stage);
        map.onCreate();
        bridge.map = map;
        setContentView(stage);
        web.loadUrl("file:///android_asset/app.html");

        // Beim ersten Start führt die Oberfläche selbst durch die Berechtigungen.
        if (Setup.isDone(this)) requestNeededPermissions();
    }

    /** Der Zug von oben: derselbe Abgleich wie der Einstellungs-Knopf, nur durch die
     *  Geste ausgelöst. Der Spinner stoppt erst, wenn Health den Abgleich beendet hat. */
    private void startPullSync() {
        final String r = bridge.syncHealthDays();
        if (r == null || !r.startsWith("Pulling")) {
            // Kein Lauf gestartet (Freigabe fehlt, keine Tage): Spinner sofort zurück.
            pullWrap.setRefreshing(false);
            return;
        }
        new Thread(() -> {
            final long end = System.currentTimeMillis() + 120000;
            try {
                while (System.currentTimeMillis() < end) {
                    if (pullWrap == null || !pullWrap.isRefreshing()) return;
                    final String p = bridge.syncProgress();
                    if (p != null && (p.contains("\"message\":\"Import finished")
                            || p.contains("\"message\":\"Import stopped"))) break;
                    Thread.sleep(500);
                }
            } catch (Throwable t) { }
            pullWrap.post(() -> { if (pullWrap != null) pullWrap.setRefreshing(false); });
        }, "pull-sync-poll").start();
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        java.util.List<String> need = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) {
            Log.w("PERM", "asking for " + need.size() + " permission(s)");
            requestPermissions(need.toArray(new String[0]), 7);
        } else {
            Log.w("PERM", "all permissions already granted");
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == Journal.RC_MIC) {
            journal.onMicPermission(res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED);
            return;
        }
        for (int i = 0; i < perms.length && i < res.length; i++) {
            Log.w("PERM", perms[i].replace("android.permission.", "") + " -> "
                    + (res[i] == PackageManager.PERMISSION_GRANTED ? "granted" : "DENIED"));
        }
        // Nicht neu laden: die Oberfläche fragt den Zustand selbst ab und zeichnet neu.
        if (web != null) web.evaluateJavascript("window.__onResume&&window.__onResume()", null);
    }

    /** Läuft die Aufzeichnung laut Einstellung, aber der Dienst nicht, hier wieder anwerfen. */
    @Override
    protected void onResume() {
        super.onResume();
        map.view.onResume();
        boolean wasRunning = getSharedPreferences("timeline", MODE_PRIVATE).getBoolean("running", false);
        if (wasRunning && !TrackService.isRunning()) {
            Log.w("APP", "recording was on, service missing, restarting it");
            try {
                android.content.Intent i = new android.content.Intent(this, TrackService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            } catch (Exception e) {
                Log.w("APP", "restart of service failed: " + e);
            }
        }
        // Nach den Einstellungen zurück: Oberfläche soll den neuen Zustand zeigen.
        if (web != null) web.evaluateJavascript("window.__onResume&&window.__onResume()", null);
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == Journal.RC_PHOTO) journal.onPhotoResult(res);
        if (req == Journal.RC_PICK_PHOTO || req == Journal.RC_PICK_AUDIO) {
            journal.onImportResult(req, res, data);
        }
    }

    @Override
    protected void onStop() {
        if (journal != null) journal.onStop();
        map.view.onStop();
        super.onStop();
    }

    @Override
    protected void onStart() {
        super.onStart();
        map.view.onStart();
        Packs.setListener(() -> runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript("window.__refresh&&window.__refresh()", null);
        }));
        if (Setup.isDone(this)) Fetcher.checkCatalog(this, System.currentTimeMillis());
    }

    @Override
    protected void onPause() {
        map.view.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        Packs.setListener(null);
        map.view.onDestroy();
        super.onDestroy();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        map.view.onLowMemory();
    }

    @Override
    public void onBackPressed() {
        if (journal != null && journal.overlayOpen) {
            web.evaluateJavascript("window.__journalBack&&window.__journalBack()", null);
        } else if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
