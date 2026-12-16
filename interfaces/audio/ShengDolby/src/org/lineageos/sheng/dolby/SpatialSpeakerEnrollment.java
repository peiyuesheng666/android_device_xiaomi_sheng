// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

/** AudioService persists membership independently of the OReality preference. */
abstract class SpatialSpeakerEnrollment {
    abstract boolean owned();
    abstract boolean saveOwnership(boolean owned);
    abstract boolean available();
    abstract boolean enabled();
    abstract boolean savedOff();
    abstract void setEnabledForSpeaker(boolean enabled);

    // AdiDeviceState.toPersistableString: type,address,saEnabled,tracker,trackerEnabled[,internalType[,category]].
    // Other canonical transaural devices and the stereo migration markers cannot acknowledge this speaker.
    static boolean speakerSavedOff(String inventory, int type, int internalType) {
        if (inventory == null) return false;
        for (String entry : inventory.split("\\|")) {
            String[] f = entry.split(",", -1);
            if (f.length >= 5 && f.length <= 7 && f[0].equals(Integer.toString(type)) && f[1].isEmpty()
                    && (f.length == 5 || f[5].equals(Integer.toString(internalType)))) return "0".equals(f[2]);
        }
        return false;
    }

    final boolean acquire() {
        if (!available()) return false;
        if (enabled()) return owned(); // Preserve a pre-existing system or user setting.
        if (!owned() && !saveOwnership(true)) return false;
        setEnabledForSpeaker(true);
        return enabled();
    }

    final void release() {
        if (!owned() || !available()) return;
        if (enabled()) setEnabledForSpeaker(false);
        if (available() && !enabled() && savedOff()) saveOwnership(false);
    }
}
