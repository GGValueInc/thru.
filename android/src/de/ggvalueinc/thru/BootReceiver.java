package de.ggvalueinc.thru;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Startet die Aufzeichnung nach einem Neustart neu — nur wenn der Nutzer
 * "Standort immer erlauben" gegeben hat, sonst würde der Start abgelehnt.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        boolean wasRunning = ctx.getSharedPreferences("timeline", Context.MODE_PRIVATE)
                .getBoolean("running", false);
        if (!wasRunning) return;
        if (Build.VERSION.SDK_INT >= 29
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                   != PackageManager.PERMISSION_GRANTED) return;
        KeepAlive.schedule(ctx);
        try {
            Intent i = new Intent(ctx, TrackService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Exception ignored) {
            // Das System kann den Start verweigern; dann bleibt es bis zum Öffnen der App aus
        }
    }
}
