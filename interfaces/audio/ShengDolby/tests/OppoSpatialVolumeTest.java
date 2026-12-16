// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class OppoSpatialVolumeTest {
    // Saved AudioSystem.getStreamVolumeDB(MUSIC, step, DEVICE_OUT_SPEAKER) observations.
    private static final float[] CURVE = {
        -758f, -55.157894f, -51.36842f, -47.57895f, -43.789474f, -40f, -37.7f,
        -35.4f, -33.1f, -30.8f, -28.5f, -26.2f, -23.9f, -21.6f, -19.300001f,
        -17f, -15.3f, -13.6f, -11.9f, -10.2f, -8.5f, -6.799999f, -5.0999994f,
        -3.3999996f, -1.6999998f, 0f
    };
    private static final int[] PROFILE = {
        0, 1, 1, 2, 3, 3, 4, 4, 5, 6, 6, 7, 8, 8, 9, 10, 10, 11, 12, 12, 13, 13, 14, 15, 15, 16
    };

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void verifyWire(OppoSpatialVolume volume, int index, float db, int bank) {
        byte[] wire = volume.tuning(bank);
        ByteBuffer b = ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);
        check(wire.length == 16 && b.getInt() == 0 && b.getInt() == index
                && b.getInt() == Float.floatToRawIntBits(db) && b.getInt() == bank,
                "wrong native tuning for index " + index);
    }

    private static void verifyTransitions() {
        // Include direct jumps over the donor limit, return to low volume and reopen at max.
        for (int old = 0; old <= 25; old++) {
            for (int step = 0; step <= 25; step++) {
                OppoSpatialVolume next = OppoSpatialVolume.fromSpeaker(step, 25, false, CURVE[step]);
                check(next.matches(PROFILE[old], CURVE[old]) == (old == step),
                        "missed or spurious update " + old + " -> " + step);
                for (int bank = 0; bank <= 1; bank++) verifyWire(next, PROFILE[step], CURVE[step], bank);
            }
        }
        OppoSpatialVolume adjusted = OppoSpatialVolume.fromSpeaker(1, 25, false, -22.5f);
        check(adjusted.matches(1, -22.5f) && !adjusted.matches(1, CURVE[1]), "port gain update");
        check(!adjusted.matches(2, -22.5f), "index-only update");
    }

    private static OppoSpatialStatus status(int io, long instance, int bank, int cap, int device) {
        byte[] wire = ByteBuffer.allocate(OppoSpatialStatus.SIZE).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0, 1).putInt(4, io).putLong(8, instance).putInt(52, cap)
                .putInt(56, 16).putFloat(60, 0f).putInt(64, bank).putInt(68, device).array();
        return new OppoSpatialStatus(wire, io);
    }

    private static void verifyReadback() {
        OppoSpatialVolume top = OppoSpatialVolume.fromSpeaker(25, 25, false, 0f);
        OppoSpatialStatus original = status(77, 1L, 0, 6, 2);
        OppoSpatialStatus reopened = status(77, 2L, 0, 6, 2);
        check(!top.isApplied(original, null, 0), "before first write");
        check(top.isApplied(original, original, 0), "confirmed at full volume");
        check(!top.isApplied(reopened, original, 0), "new instance on same IO");
        check(!top.isApplied(status(81, 1L, 0, 6, 2), original, 0), "new IO");
        check(top.isApplied(reopened, reopened, 0), "confirmed after reapply");
        check(!top.isApplied(reopened, reopened, 1), "rotation changed");
        check(!top.isApplied(status(77, 2L, 0, 0, 2), reopened, 0), "stream closed");
        check(!top.isApplied(status(77, 2L, 0, 6, 128), reopened, 0), "speaker lost");
        OppoSpatialVolume quieter = OppoSpatialVolume.fromSpeaker(24, 25, false, CURVE[24]);
        check(!quieter.isApplied(reopened, reopened, 0), "stale volume readback");
    }

    public static void main(String[] args) {
        for (int step = 0; step <= 25; step++) {
            for (boolean muted : new boolean[] {false, true}) {
                OppoSpatialVolume v = OppoSpatialVolume.fromSpeaker(step, 25, muted, CURVE[step]);
                check(v != null && v.matches(PROFILE[step], CURVE[step]), "volume " + step);
                check(v.silent == (muted || step == 0), "mute state " + step);
            }
        }
        verifyTransitions();
        verifyReadback();
        for (float floor : new float[] {-758f, Float.NEGATIVE_INFINITY}) {
            for (int step : new int[] {0, 12}) {
                OppoSpatialVolume v = OppoSpatialVolume.fromSpeaker(step, 25, false, floor);
                check(v.silent && v.matches(PROFILE[step], -758f), "zero gain");
            }
        }
        for (float invalid : new float[] {Float.NaN, Float.POSITIVE_INFINITY, -759f, .01f}) {
            check(OppoSpatialVolume.fromSpeaker(1, 25, true, invalid) == null, "invalid dB");
        }
        check(OppoSpatialVolume.fromSpeaker(-1, 25, false, 0f) == null, "unset index");
        check(OppoSpatialVolume.fromSpeaker(26, 25, false, 0f) == null, "high index");
        check(OppoSpatialVolume.fromSpeaker(1, 0, false, 0f) == null, "unset range");
        check(OppoSpatialVolume.fromSpeaker(1, 24, false, 0f) == null, "unexpected range");
        try {
            OppoSpatialVolume.fromSpeaker(25, 25, false, 0f).tuning(2);
            throw new AssertionError("accepted invalid bank");
        } catch (IllegalArgumentException expected) { }
    }
}
