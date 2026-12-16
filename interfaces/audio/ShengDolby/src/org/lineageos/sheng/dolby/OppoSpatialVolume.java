// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Read-only MUSIC volume snapshot for sheng's built-in speaker spatializer. */
final class OppoSpatialVolume {
    private static final int SHENG_MAX = 25;
    private static final int C17_MAX = 16;
    private static final float ZERO_GAIN_DB = -758f;

    final int index;
    final float db;
    final boolean silent;

    private OppoSpatialVolume(int index, float db, boolean silent) {
        this.index = index;
        this.db = db;
        this.silent = silent;
    }

    /**
     * Supply the speaker's device-specific MUSIC step, mute flag and attenuation together.
     * Use the port attenuation when available, or the current speaker policy curve in dB.
     * Null means the snapshot cannot be used. Silence remains a valid configuration.
     */
    static OppoSpatialVolume fromSpeaker(int step, int maxStep, boolean muted, float db) {
        if (maxStep != SHENG_MAX || step < 0 || step > maxStep) return null;
        // AudioManager exposes AudioSystem's zero-gain floor as negative infinity.
        if (db == Float.NEGATIVE_INFINITY) db = ZERO_GAIN_DB;
        if (!Float.isFinite(db) || db < ZERO_GAIN_DB || db > 0f) return null;

        // Board adaptation: AudioService.rescaleIndex's nearest-step rule, with zero minima.
        // The c17 receiver expects a separate 0..16 index and a float attenuation.
        int index = (step * C17_MAX + maxStep / 2) / maxStep;
        return new OppoSpatialVolume(index, db, muted || step == 0 || db == ZERO_GAIN_DB);
    }

    /** Compare the two volume controls on every sample, even within a single c17 index. */
    boolean matches(int reportedIndex, float reportedDb) {
        return index == reportedIndex && db == reportedDb;
    }

    /** A reopened effect needs its own tuning, even if its initial readback looks identical. */
    boolean isApplied(OppoSpatialStatus current, OppoSpatialStatus lastWrite, int bank) {
        return current != null && current.sameOutput(lastWrite) && current.device == 2
                && current.cap > 0 && current.bank == bank && matches(current.index, current.db);
    }

    /** SHENG_SPATIAL_PARAM_TUNING, with automatic channel cap and the caller's rotation bank. */
    byte[] tuning(int bank) {
        if (bank != 0 && bank != 1) throw new IllegalArgumentException("Invalid speaker bank");
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0).putInt(index).putFloat(db).putInt(bank).array();
    }
}
