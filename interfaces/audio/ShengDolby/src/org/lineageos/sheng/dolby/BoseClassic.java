// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import java.util.Arrays;

/** K90 classic user programs on sheng's own calibrated DAP. Audio worker only. */
final class BoseClassic {
    private static final String JOURNAL = "bose.original.v1";
    private static final int[] FIELDS = {StockDms.IEQ, StockDms.DIALOG, StockDms.DIALOG_AMOUNT};
    private static final int[][] VALUES = {{0, 1, 3}, {2, 1, 3}, {0, 1, 5}};
    private final SharedPreferences prefs;
    BoseClassic(SharedPreferences prefs) { this.prefs = prefs; }
    static boolean valid(int program) { return program >= 0 && program < VALUES.length; }
    private static int profile(int program) { return program == 0 ? 0 : 2; }
    private static int[] read(AudioEffect e, int profile) {
        int[] values = new int[FIELDS.length];
        for (int i = 0; i < values.length; i++) values[i] = StockDms.getPortScalar(e, profile, 0, FIELDS[i]);
        return values;
    }
    private static void write(AudioEffect e, int profile, int[] values) {
        int[] actual = read(e, profile);
        for (int i = 0; i < values.length; i++)
            if (actual[i] != values[i]) StockDms.setSpeakerScalar(e, profile, FIELDS[i], values[i]);
        long deadline = android.os.SystemClock.uptimeMillis() + 600;
        while (!Arrays.equals(values, read(e, profile))) {
            if (android.os.SystemClock.uptimeMillis() >= deadline)
                throw new IllegalStateException("Speaker profile readback mismatch");
            android.os.SystemClock.sleep(20);
        }
    }
    private int[] journal() {
        String raw = prefs.getString(JOURNAL, null);
        if (raw == null) return null;
        String[] parts = raw.split(":", -1);
        if (parts.length != 5) throw new IllegalStateException("Invalid speaker profile journal");
        int[] j = new int[5];
        for (int i=0; i<5; i++) j[i] = Integer.parseInt(parts[i]);
        if (j[0]<0 || j[0]>8 || (j[1]!=0 && j[1]!=2) || j[2]<0 || j[2]>3 || j[3]<0 || j[3]>1 || j[4]<0 || j[4]>16)
            throw new IllegalStateException("Unsupported speaker profile baseline");
        return j;
    }
    void restore(AudioEffect e) {
        int[] j = journal();
        if (j == null) return;
        // Opcode 2 addresses the stored profile and speaker, independent of the current output.
        write(e, j[1], Arrays.copyOfRange(j, 2, 5));
        StockDms.setProfile(e, j[0]);
        if (!prefs.edit().remove(JOURNAL).commit()) throw new IllegalStateException("Could not clear speaker profile journal");
    }
    void apply(AudioEffect e, int program) {
        if (!valid(program)) throw new IllegalArgumentException("Unknown classic program");
        int profile = profile(program);
        int[] j = journal();
        if (j != null && j[1] != profile) { restore(e); j = null; }
        if (j == null) {
            int original = StockDms.getProfile(e);
            int[] a = read(e, profile);
            if (original<0 || original>8 || a[0]<0 || a[0]>3 || a[1]<0 || a[1]>1 || a[2]<0 || a[2]>16)
                throw new IllegalStateException("Cannot safely restore speaker baseline");
            String raw = original+":"+profile+":"+a[0]+":"+a[1]+":"+a[2];
            if (!prefs.edit().putString(JOURNAL, raw).commit()) throw new IllegalStateException("Could not save speaker baseline");
        }
        StockDms.setProfile(e, profile);
        write(e, profile, VALUES[program]);
    }
    boolean matches(AudioEffect e, int program) {
        return valid(program) && StockDms.getProfile(e) == profile(program)
                && Arrays.equals(read(e, profile(program)), VALUES[program]);
    }
}
