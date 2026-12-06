// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.audiofx.AudioEffect;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Classic programs on the three non-spatial headphone ports. Called on the audio worker. */
final class BoseHeadphones {
    private static final String JOURNAL = "bose.headphone.original.v1";
    private static final String[] DEFAULT = {"default_headphone", "default_bluetooth", "default_usb"};
    private static final String BASS = "super_bass", VOICE = "super_loudness";
    private final SharedPreferences prefs;
    private int expectedProfile;

    BoseHeadphones(SharedPreferences preferences) { prefs = preferences; }

    // A2DP must have already passed the media route's headphone category/class check.
    static int port(int filteredType) {
        switch (filteredType) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return 0;
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return 3;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return 4;
            case AudioDeviceInfo.TYPE_USB_HEADSET: return 5;
            default: return -1;
        }
    }

    private static String text(AudioEffect e, int key, int capacity) {
        byte[] bytes = new byte[capacity];
        int count = e.getParameter(key, bytes);
        if (count <= 0 || count > capacity) throw new IllegalStateException("DMS string read " + count);
        return new String(bytes, 0, count, StandardCharsets.US_ASCII).trim();
    }

    private static String tuning(AudioEffect e, int port, int opcode) {
        byte[] size = new byte[4];
        if (e.getParameter((port << 16) | 2, size) != size.length)
            throw new IllegalStateException("Missing DMS tuning length");
        int length = ByteBuffer.wrap(size).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (length < 1 || length > 4092) throw new IllegalStateException("Invalid DMS tuning length");
        return text(e, (port << 16) | opcode, (length + 4) & ~3);
    }

    static boolean available(AudioEffect e, int port) {
        if (port < 3 || port > 5) return false;
        List<String> names = Arrays.asList(tuning(e, port, 1).split("\\s+"));
        String selected = tuning(e, port, 4);
        return names.containsAll(Arrays.asList(DEFAULT[port - 3], BASS, VOICE, selected))
                && selected.matches("[A-Za-z0-9_]+") && !selected.contains("spatial")
                && "Bose_Bass".equals(text(e, (9 << 16) | 6, 32))
                && "Bose_Loudness".equals(text(e, (10 << 16) | 6, 32));
    }

    private static String target(int port, int program) {
        if (!BoseClassic.valid(program) || port < 3 || port > 5)
            throw new IllegalArgumentException("Unknown Bose headphone program or port");
        return program == 0 ? DEFAULT[port - 3] : program == 1 ? BASS : VOICE;
    }

    private static void selectTuning(AudioEffect e, int port, String name) {
        if (name.equals(tuning(e, port, 4))) return;
        byte[] id = name.getBytes(StandardCharsets.US_ASCII);
        byte[] command = ByteBuffer.allocate(4 + id.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(port).put(id).array();
        if (e.setParameter(4, command) != AudioEffect.SUCCESS)
            throw new IllegalStateException("DMS tuning write failed");
        long deadline = SystemClock.uptimeMillis() + 600;
        while (!name.equals(tuning(e, port, 4))) {
            if (SystemClock.uptimeMillis() >= deadline) throw new IllegalStateException("DMS tuning readback mismatch");
            SystemClock.sleep(20);
        }
    }

    private static boolean awaitProfile(AudioEffect e, int id) {
        long deadline = SystemClock.uptimeMillis() + 600;
        while (StockDms.getProfile(e) != id) {
            if (SystemClock.uptimeMillis() >= deadline) return false;
            SystemClock.sleep(20);
        }
        return true;
    }

    private static void selectProfile(AudioEffect e, int id) {
        if (StockDms.getProfile(e) == id) return;
        if (id <= 8) {
            StockDms.setProfile(e, id);
            // The vendor handler consumes commands asynchronously. Check after it settles.
            if (!awaitProfile(e, id) && id > 3 && StockDms.getProfile(e) == id - 4)
                StockDms.requestBoseProfile(e, id + 4);
        } else {
            // Surround off maps 13/14 to 9/10. With surround on 13/14 are out of range
            // and ignored, then the canonical 9/10 are accepted. Never visit Music.
            StockDms.requestBoseProfile(e, id + 4);
            if (awaitProfile(e, id)) return;
            StockDms.requestBoseProfile(e, id);
        }
        if (!awaitProfile(e, id)) throw new IllegalStateException("DMS headphone profile readback mismatch");
    }

    void releaseExcept(AudioEffect e, int keepPort) {
        String saved = prefs.getString(JOURNAL, null);
        if (saved == null) return;
        String[] parts = saved.split(":", -1);
        if (parts.length != 3) throw new IllegalStateException("Invalid headphone journal");
        int port = Integer.parseInt(parts[0]), profile = Integer.parseInt(parts[1]);
        if (port < 3 || port > 5 || profile < 0 || profile > 8 || !parts[2].matches("[A-Za-z0-9_]+"))
            throw new IllegalStateException("Invalid headphone baseline");
        if (keepPort == port) return;
        // A route change can select a spatial tuning, or another controller can take
        // the global profile. Release only values the Classic session could have set.
        String current = tuning(e, port, 4);
        if (!current.matches("[A-Za-z0-9_]+")) throw new IllegalStateException("Missing current tuning");
        if (current.equals(BASS) || current.equals(VOICE) || current.equals(DEFAULT[port - 3]))
            selectTuning(e, port, parts[2]);
        int currentProfile = StockDms.getProfile(e);
        if (currentProfile < 0 || currentProfile > 10) throw new IllegalStateException("Unknown active profile");
        if (currentProfile == 9 || currentProfile == 10) selectProfile(e, profile);
        if (!prefs.edit().remove(JOURNAL).commit()) throw new IllegalStateException("Cannot release headphone journal");
    }

    void apply(AudioEffect e, int port, int program) {
        String name = target(port, program);
        releaseExcept(e, port);
        if (!available(e, port)) throw new IllegalStateException("Missing headphone programs");
        if (!prefs.contains(JOURNAL)) {
            int original = StockDms.getProfile(e);
            String tuning = tuning(e, port, 4);
            if (original < 0 || original > 8 || !tuning.matches("[A-Za-z0-9_]+"))
                throw new IllegalStateException("Cannot restore headphone baseline");
            if (!prefs.edit().putString(JOURNAL, port + ":" + original + ":" + tuning).commit())
                throw new IllegalStateException("Cannot save headphone baseline");
        }
        expectedProfile = program == 0 ? StockDms.getProfile(e) : program + 8;
        if (program != 0) selectProfile(e, expectedProfile);
        selectTuning(e, port, name);
    }

    boolean matches(AudioEffect e, int port, int program) {
        return target(port, program).equals(tuning(e, port, 4))
                && StockDms.getProfile(e) == expectedProfile;
    }
}
