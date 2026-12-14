package de.ggvalueinc.thru;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Einrichtung beim ersten Start: Berechtigungen, Hintergrund-Standort und
 * Autostart. Die Oberfläche führt durch vier Schritte; hier liegen nur die
 * Systemaufrufe und der gemerkte Zustand.
 */
public class Setup {

    static final int REQ = 7;
    private static final String PREFS = "timeline";
    private static final String KEY = "setup_done";

    public static boolean isDone(Context ctx) {
        return prefs(ctx).getBoolean(KEY, false);
    }

    public static void setDone(Context ctx, boolean v) {
        prefs(ctx).edit().putBoolean(KEY, v).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean granted(Context ctx, String perm) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    /** Zustand als JSON: was schon erlaubt ist, und ob die Einrichtung durch ist. */
    public static String state(Context ctx) {
        boolean notif = Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.POST_NOTIFICATIONS);
        boolean fine = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION);
        boolean bg = granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION);
        boolean act = Build.VERSION.SDK_INT < 29 || granted(ctx, Manifest.permission.ACTIVITY_RECOGNITION);
        return "{\"done\":" + isDone(ctx)
                + ",\"notif\":" + notif
                + ",\"loc\":" + fine
                + ",\"bg\":" + bg
                + ",\"act\":" + act + "}";
    }

    /** Meldung, Standort und Bewegungsmelder in einem Rutsch anfragen. */
    public static void askCore(Activity a) {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && !granted(a, Manifest.permission.POST_NOTIFICATIONS))
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!granted(a, Manifest.permission.ACCESS_FINE_LOCATION)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 29 && !granted(a, Manifest.permission.ACTIVITY_RECOGNITION))
            need.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (need.isEmpty()) {
            Log.w("PERM", "nothing to ask, all granted");
            return;
        }
        Log.w("PERM", "setup asks for " + need.size() + " permission(s)");
        a.requestPermissions(need.toArray(new String[0]), REQ);
    }

    /**
     * „Immer zulassen" lässt sich seit Android 11 nur noch in den Einstellungen
     * setzen, nicht per Dialog. Deshalb direkt auf die Seite dieser App.
     */
    public static void openBackground(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            Log.w("SETUP", "app settings failed: " + e);
        }
    }

    /**
     * Autostart-Sperren sitzen bei jedem Hersteller woanders. Wir probieren die
     * bekannten Seiten der Reihe nach und landen sonst bei den App-Einstellungen.
     */
    public static void openAutostart(Activity a) {
        String[][] known = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
                {"com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"}
        };
        for (String[] c : known) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (a.getPackageManager().resolveActivity(i, 0) != null) {
                    a.startActivity(i);
                    Log.w("SETUP", "autostart screen: " + c[0]);
                    return;
                }
            } catch (Exception ignored) { }
        }
        Log.w("SETUP", "no autostart screen found, falling back to app settings");
        openBackground(a);
    }
}
