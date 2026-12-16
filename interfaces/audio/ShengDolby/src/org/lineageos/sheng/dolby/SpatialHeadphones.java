// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Route, membership and instance checks for the stationary Bluetooth renderer. */
final class SpatialHeadphones {
    static final int RENDER_MODE = 0x53485004, DRY = 1, TUNED = 2;
    static final int UNKNOWN = -1, OFF = 0, ON = 1;

    static boolean transport(int type, int internal) {
        return (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP &&
                (internal == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP ||
                 internal == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES)) ||
                (type == AudioDeviceInfo.TYPE_BLE_HEADSET && internal == AudioSystem.DEVICE_OUT_BLE_HEADSET);
    }

    static boolean confirmed(int type, int internal, int category, boolean headphoneClass) {
        return transport(type, internal) && (category == AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES ||
                (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && category == AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN
                        && headphoneClass));
    }

    static boolean sameEndpoint(int type, String address, int otherType, String otherAddress) {
        return type == otherType && address != null && !address.isEmpty() && address.equals(otherAddress);
    }

    static String key(int internal, String address) {
        return "oreality.spatial.bt." + internal + "." + address;
    }

    // AudioService's public compatibility list only preserves public type and address. Refuse
    // ambiguous aliases before mutating membership. Older inventory without native identity is unknown.
    static int membership(String inventory, int type, int internal, String address) {
        int found = UNKNOWN;
        if (inventory == null) return found;
        for (String row : inventory.split("\\|")) {
            String[] f = row.split(",", -1);
            if (f.length < 2 || !String.valueOf(type).equals(f[0]) || !address.equals(f[1])) continue;
            if (found != UNKNOWN || f.length < 6 || !String.valueOf(internal).equals(f[5])) return UNKNOWN;
            if ("0".equals(f[2])) found = OFF;
            else if ("1".equals(f[2])) found = ON;
            else return UNKNOWN;
        }
        return found;
    }

    /** AudioService has no membership ownership token. Only claim a confirmed transition from off. */
    abstract static class Member {
        abstract int saved();
        abstract boolean enabled();
        abstract void enable(boolean on);
        abstract boolean remember(boolean owned);

        final int state() {
            int saved = saved();
            return saved == (enabled() ? ON : OFF) ? saved : UNKNOWN;
        }

        final boolean awaitingEnabledSave() {
            return saved() == OFF && enabled();
        }

        final boolean acquire() {
            int state = state();
            if (state == ON) return true;
            if (state != OFF) return false;
            enable(true);
            if (!enabled()) return false;
            // Keep the receipt for this observed transition, but defer renderer writes
            // until the matching persisted member also reads ON.
            if (remember(true)) return state() == ON;
            enable(false);
            return false;
        }

        // Invoked only for the exact member in the ownership receipt.
        final boolean release() {
            if (state() == ON) enable(false);
            return state() == OFF && remember(false);
        }
    }

    static boolean binaural(byte[] modes) {
        return modes.length == 3 && modes[0] == 2 && ((modes[1] == 0 && modes[2] == 1)
                || (modes[1] == 1 && modes[2] == 0));
    }

    static byte[] tuning() {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0).putInt(16).putFloat(0f).putInt(1).array();
    }

    static byte[] dry(long instance) {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(1).putInt(DRY).putLong(instance).array();
    }

    interface RenderControl {
        int mode(long instance);
        void requestDry(long instance);
    }

    /** True once the owned instance has gone away or has acknowledged DRY. */
    static boolean clearInstance(long owned, long attached, RenderControl control) {
        if (owned == 0 || attached == 0) return false;
        if (owned != attached) return true;
        int mode = control.mode(owned);
        if (mode == TUNED) {
            control.requestDry(owned);
            mode = control.mode(owned);
        }
        return mode == DRY;
    }

    static int mode(byte[] bytes, long instance) {
        if (bytes.length != 16 || instance == 0) return UNKNOWN;
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != 1 || b.getLong(8) != instance) return UNKNOWN;
        int mode = b.getInt(4);
        return mode == DRY || mode == TUNED ? mode : UNKNOWN;
    }

    static boolean applied(OppoSpatialStatus s, int internal, int mode) {
        return mode == TUNED && s.device == internal && s.cap > 0 && s.index == 16 && s.db == 0f && s.bank == 1;
    }

    private SpatialHeadphones() { }
}
