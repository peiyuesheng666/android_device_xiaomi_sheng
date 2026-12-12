package org.lineageos.sheng.batterymodes;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import java.util.ArrayList;

public final class ModeProvider extends ContentProvider {
    private static final String PREFIX = "com.android.settings.";
    private static final String URI = "content://org.lineageos.sheng.batterymodes.settings";
    private static final String[] KEYS = {"sheng_performance", "sheng_screen_charge", "sheng_full_charge"};

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        getContext().enforceCallingOrSelfPermission("android.permission.WRITE_SECURE_SETTINGS", method);
        if (android.os.UserHandle.myUserId() != 0) return null;
        String key = extras == null ? null : extras.getString(PREFIX + "keyhint");
        Bundle result = new Bundle();
        if ("getEntryData".equals(method) || "getSwitchData".equals(method)) {
            ArrayList<Bundle> entries = new ArrayList<>();
            for (String name : KEYS) {
                Bundle entry = new Bundle();
                entry.putString(PREFIX + "category", PREFIX + "category.ia.battery");
                entry.putString(PREFIX + "keyhint", name);
                entry.putString(PREFIX + "title", getContext().getString(name.equals(KEYS[0])
                        ? R.string.performance : name.equals(KEYS[2]) ? R.string.full : R.string.charge));
                entry.putString(PREFIX + "group_key", "percentage_category");
                entry.putString(PREFIX + "switch_uri", URI);
                entry.putString(PREFIX + "summary_uri", URI);
                if (name.equals(key)) return entry;
                entries.add(entry);
            }
            result.putParcelableArrayList("entry_data", entries);
            result.putParcelableArrayList("switch_data", entries);
            return result;
        }
        boolean charge = KEYS[1].equals(key);
        boolean full = KEYS[2].equals(key);
        if (!full && !charge && !KEYS[0].equals(key)) return null;
        Modes modes = (Modes) getContext().getApplicationContext();
        switch (method) {
            case "isChecked":
                result.putBoolean("checked_state", full ? modes.full() : modes.enabled(charge));
                break;
            case "getDynamicSummary":
                result.putString(PREFIX + "summary", getContext().getString(full ? R.string.full_summary : charge
                        ? R.string.charge_summary : R.string.performance_summary));
                break;
            case "onCheckedChanged":
                boolean ok = extras.containsKey("checked_state") && (full ? modes.changeFull(extras.getBoolean("checked_state")) : modes.change(charge,
                        extras.getBoolean("checked_state")));
                result.putBoolean("set_checked_error", !ok);
                if (!ok) result.putString("set_checked_error_message", getContext().getString(R.string.error));
                getContext().getContentResolver().notifyChange(Uri.parse(URI + "/isChecked/" + key), null);
                break;
            default: return null;
        }
        return result;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
