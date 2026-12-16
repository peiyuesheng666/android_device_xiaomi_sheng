// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Version 1 of the sheng output-stage AELI status, sampled on the AudioSystem owner's IO. */
final class OppoSpatialStatus {
    static final int SIZE = 88;
    final int io, device, flags, width, maximum, cap, index, bank;
    final long instance, frames;
    final float db;

    OppoSpatialStatus(byte[] wire, int output) {
        ByteBuffer b = ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);
        if (wire.length != SIZE || b.getInt(0) != 1 || output <= 0 || b.getInt(4) != output
                || b.getLong(8) == 0) throw new IllegalArgumentException("Foreign spatializer status");
        io = output;
        instance = b.getLong(8);
        frames = b.getLong(16);
        width = b.getInt(44);
        maximum = b.getInt(48);
        cap = b.getInt(52);
        index = b.getInt(56);
        db = b.getFloat(60);
        bank = b.getInt(64);
        device = b.getInt(68);
        flags = b.getInt(72);
    }

    boolean sameOutput(OppoSpatialStatus other) {
        return other != null && io == other.io && instance == other.instance;
    }

    boolean advancing(OppoSpatialStatus prior) {
        return advancing(prior, 2);
    }

    boolean advancing(OppoSpatialStatus prior, int expectedDevice) {
        return sameOutput(prior) && device == expectedDevice && prior.device == expectedDevice && flags == 1
                && prior.flags == 1
                && cap > 0 && frames > prior.frames;
    }

    boolean unsupportedCap() {
        int effective = Math.min(width, maximum);
        return effective > 0 && effective != 2 && effective != 4 && effective != 6
                && effective != 8 && effective != 12;
    }
}
