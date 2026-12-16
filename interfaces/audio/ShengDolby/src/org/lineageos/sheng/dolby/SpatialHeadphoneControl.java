// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioDeviceAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.Spatializer;
import android.provider.Settings;

/** Accessed only on the audio worker. Keep separate receipts for membership and native tuning. */
final class SpatialHeadphoneControl implements SpatialHeadphones.RenderControl {
    private static final String MEMBER_TYPE = "oreality.spatial.memberType", MEMBER_ADDR = "oreality.spatial.memberAddress";
    private static final String WET = "oreality.spatial.wetInstance", WET_ROUTE = "oreality.spatial.wetRoute";
    private static final String WET_BOOT = "oreality.spatial.wetBoot";
    private final int boot;
    private final Context context;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final Spatializer spatial;

    SpatialHeadphoneControl(Context context, SharedPreferences prefs, AudioManager audio, Spatializer spatial) {
        this.context = context;
        boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        this.prefs = prefs;
        this.audio = audio;
        this.spatial = spatial;
    }

    boolean confirmed(AudioDeviceAttributes d) {
        String address = d.getAddress();
        if (d.getRole() != AudioDeviceAttributes.ROLE_OUTPUT || !SpatialHeadphones.transport(d.getType(), d.getInternalType())
                || !BluetoothAdapter.checkBluetoothAddress(address) || "02:00:00:00:00:00".equals(address)
                || "00:00:00:00:00:00".equals(address)) return false;
        int category = audio.getBluetoothAudioDeviceCategory(address);
        boolean headphoneClass = false;
        if (category == AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN && d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            BluetoothClass cls = adapter == null ? null : adapter.getRemoteDevice(address).getBluetoothClass();
            headphoneClass = cls != null && OReality.isBluetoothHeadphoneClass(cls.getDeviceClass());
        }
        return SpatialHeadphones.confirmed(d.getType(), d.getInternalType(), category, headphoneClass);
    }

    boolean awaitingEnabledSave(AudioDeviceAttributes d) {
        return member(d).awaitingEnabledSave();
    }

    private SpatialHeadphones.Member member(AudioDeviceAttributes d) {
        return new SpatialHeadphones.Member() {
            int saved() {
                String inventory = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.AUDIO_DEVICE_INVENTORY);
                return SpatialHeadphones.membership(inventory, d.getType(), d.getInternalType(), d.getAddress());
            }
            boolean enabled() { return spatial.getCompatibleAudioDevices().stream().anyMatch(d::equalTypeAddress); }
            void enable(boolean on) {
                if (on) spatial.addCompatibleAudioDevice(d);
                else spatial.removeCompatibleAudioDevice(d);
            }
            boolean remember(boolean owned) {
                var edit = prefs.edit();
                if (owned) edit.putInt(MEMBER_TYPE, d.getInternalType()).putString(MEMBER_ADDR, d.getAddress());
                else edit.remove(MEMBER_TYPE).remove(MEMBER_ADDR);
                return edit.commit();
            }
        };
    }

    boolean isUnownedEnabledMember(AudioDeviceAttributes d) {
        return !prefs.contains(MEMBER_TYPE) && !prefs.contains(MEMBER_ADDR)
                && member(d).state() == SpatialHeadphones.ON;
    }

    boolean ownsMember(AudioDeviceAttributes d) {
        return SpatialHeadphones.sameEndpoint(d.getInternalType(), d.getAddress(),
                prefs.getInt(MEMBER_TYPE, 0), prefs.getString(MEMBER_ADDR, ""));
    }

    boolean acquire(AudioDeviceAttributes d) {
        int owned = prefs.getInt(MEMBER_TYPE, 0);
        if (owned != 0 && (owned != d.getInternalType() || !d.getAddress().equals(prefs.getString(MEMBER_ADDR, "")))) {
            if (!releaseMember()) return false;
        }
        return member(d).acquire();
    }

    boolean releaseMember() {
        int type = prefs.getInt(MEMBER_TYPE, 0);
        return type == 0 || member(new AudioDeviceAttributes(type, prefs.getString(MEMBER_ADDR, ""))).release();
    }

    @Override public int mode(long instance) {
        byte[] bytes = new byte[16];
        spatial.getEffectParameter(SpatialHeadphones.RENDER_MODE, bytes);
        return SpatialHeadphones.mode(bytes, instance);
    }

    boolean binaural() {
        byte[] modes = new byte[3]; // count, then two uint8 modes on the joint sheng implementation
        spatial.getEffectParameter(5, modes); // SPATIALIZER_PARAM_SUPPORTED_SPATIALIZATION_MODES
        return SpatialHeadphones.binaural(modes);
    }

    boolean ownsWet(String key, long instance) {
        return boot >= 0 && prefs.getInt(WET_BOOT, -1) == boot && prefs.getLong(WET, 0) == instance && key.equals(prefs.getString(WET_ROUTE, ""));
    }

    boolean reserveWet(String key, long instance) {
        return ownsWet(key, instance) || (boot >= 0 && prefs.getLong(WET, 0) == 0 && prefs.edit()
                .putInt(WET_BOOT, boot).putLong(WET, instance).putString(WET_ROUTE, key).commit());
    }

    boolean clearWet() {
        long owned = prefs.getLong(WET, 0);
        if (owned == 0) return true;
        if (boot < 0) return false;
        if (prefs.getInt(WET_BOOT, -1) != boot) return forgetWet();
        int io = spatial.getOutput();
        if (io <= 0) return false; // No attached handle. Reconcile when the framework reattaches.
        var s = OppoSpatial.readStatus(spatial, io);
        return SpatialHeadphones.clearInstance(owned, s.instance, this) && forgetWet();
    }

    @Override public void requestDry(long instance) {
        spatial.setEffectParameter(SpatialHeadphones.RENDER_MODE, SpatialHeadphones.dry(instance));
    }

    private boolean forgetWet() {
        return prefs.edit().remove(WET_BOOT).remove(WET).remove(WET_ROUTE).commit();
    }

    boolean hasWetReceipt() { return prefs.contains(WET); }

    boolean hasWork() { return hasWetReceipt() || prefs.contains(MEMBER_TYPE); }
}
