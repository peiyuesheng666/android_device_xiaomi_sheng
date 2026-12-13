package org.lineageos.sheng.batterymodes;

import android.app.Application;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.*;

public final class Modes extends Application {
    private SharedPreferences prefs;
    private static String key(boolean charge) { return charge ? "charge" : "performance"; }

    @Override public void onCreate() {
        super.onCreate();
        if (UserHandle.myUserId() != 0) return;
        prefs = createDeviceProtectedStorageContext().getSharedPreferences("modes", MODE_PRIVATE);
        prefs.edit().remove("charge").remove("performance").apply();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent event) {
                refresh();
            }
        }, filter, RECEIVER_NOT_EXPORTED);
        apply(false, full());
        refresh();
    }

    private synchronized void refresh() {
        if (full() || !SystemProperties.get("sys.sheng.charge.saved").isEmpty()) {
            if (!apply(true, full())) Log.e("ShengModes", "Charge request failed");
        }
    }

    synchronized boolean full() { return prefs != null && prefs.getBoolean("full", false); }

    synchronized boolean changeFull(boolean value) {
        boolean old = full();
        if (apply(false, value) && apply(true, value)
                && prefs.edit().putBoolean("full", value).commit()) return true;
        prefs.edit().putBoolean("full", old).apply();
        apply(false, old);
        apply(true, old);
        return false;
    }

    private boolean apply(boolean charge, boolean combined) {
        try {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int plug = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            boolean active = combined && (!charge || (plug & (BatteryManager.BATTERY_PLUGGED_AC | BatteryManager.BATTERY_PLUGGED_USB)) != 0);
            String prop = "sys.sheng." + key(charge);
            String node = "/sys/class/thermal/thermal_message/" + (charge ? "charger_temp" : "sconfig");
            String saved = prop + ".saved";
            String previous = SystemProperties.get(saved);
            String current = read(node);
            String request = charge ? "8" : "19";
            if (previous.isEmpty()) {
                if (!active || request.equals(current)) return true;
                if (!"-1".equals(current) && !"0".equals(current)) return false;
                SystemProperties.set(saved, current);
                previous = current;
            } else if (!request.equals(current) && !previous.equals(current)
                    && !SystemProperties.get(prop).equals(current)) {
                // A different policy took ownership. Never overwrite it.
                SystemProperties.set(saved, "");
                return !active;
            }
            String target = active ? request : previous;
            // Releasing sconfig (-1) alone leaves mi_thermald in MGAME.
            // Select the default profile before releasing our own override.
            if (!charge && !active && "-1".equals(previous)) {
                if (!requestAndWait(prop, node, "0")) return false;
                if (!"0".equals(read(node))) return false;
            }
            if (!requestAndWait(prop, node, target)) return false;
            if (!active) SystemProperties.set(saved, "");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.e("ShengModes", "Could not request mode", e);
        }
        return false;
    }

    private static boolean requestAndWait(String prop, String node, String target) throws IOException {
        SystemProperties.set(prop, target);
        for (int i = 0; i < 20; i++) {
            if (target.equals(read(node))) return true;
            SystemClock.sleep(20);
        }
        return false;
    }

    private static String read(String node) throws IOException {
        try (BufferedReader in = new BufferedReader(new FileReader(node))) {
            return in.readLine();
        }
    }
}
