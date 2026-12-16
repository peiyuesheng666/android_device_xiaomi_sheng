// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class OppoSpatialStatusTest {
    private static byte[] wire(int io, long instance, long frames, int device, int flags, int cap) {
        return ByteBuffer.allocate(88).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 1).putInt(4, io)
                .putLong(8, instance).putLong(16, frames).putInt(44, 12).putInt(48, cap)
                .putInt(52, cap).putInt(68, device).putInt(72, flags).array();
    }

    public static void main(String[] args) {
        long instance = 61619895795714L;
        var prev = new OppoSpatialStatus(wire(77, instance, 19200, 2, 1, 6), 77);
        var current = new OppoSpatialStatus(wire(77, instance, 40800, 2, 1, 6), 77);
        assert current.advancing(prev);
        assert !prev.advancing(prev) && !prev.advancing(null) && !prev.advancing(current);
        for (byte[] changed : new byte[][] {wire(77, instance+1, 40800, 2, 1, 6),
                wire(77, instance, 40800, 128, 1, 6), wire(77, instance, 40800, 2, 3, 6),
                wire(77, instance, 40800, 2, 1, 0)}) {
            assert !new OppoSpatialStatus(changed, 77).advancing(prev);
        }
        assert !new OppoSpatialStatus(wire(81, instance, 40800, 2, 1, 6), 81).advancing(prev);
        try {
            new OppoSpatialStatus(wire(77, instance, 40800, 2, 1, 6), 81);
            throw new AssertionError("accepted wrong IO");
        } catch (IllegalArgumentException expected) { }
        assert new OppoSpatialStatus(wire(77, instance, 0, 2, 0, 3), 77).unsupportedCap();
        assert !current.unsupportedCap();
    }
}
