// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** DeviceEffectProxy may succeed with an empty reply between audio patches. */
public final class HvsDeviceTest {
  private static ByteBuffer words(byte[] bytes) {
    return ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
  }
  public static void main(String[] args) {
    assert HvsDevice.classify((cmd, request, reply) -> 0, 1) != 0;
    assert HvsDevice.read((cmd, request, reply) -> 0) == null;
    assert HvsDevice.read((cmd, request, reply) -> reply.length) == null;
    assert HvsDevice.classify((cmd, request, reply) -> {
      ByteBuffer p = words(request);
      assert cmd == 5 && p.getInt() == 0 && p.getInt() == 4 && p.getInt() == 4;
      assert p.getInt() == HvsHeadphones.CLASSIFY && p.getInt() == 1;
      words(reply).putInt(-19);
      return reply.length;
    }, 1) == -19;
    HvsDevice.Snapshot status = HvsDevice.read((cmd, request, reply) -> {
      ByteBuffer p = words(request);
      assert cmd == 8 && p.getInt() == 0 && p.getInt() == 4 && p.getInt() == 28 && p.getInt() == 2;
      words(reply).putInt(0).putInt(4).putInt(28).putInt(2).putInt(7).putInt(1)
          .putInt(-1).putInt(1).putFloat(0.25f).putInt(280).putInt(100);
      return reply.length;
    });
    assert status.grant() == 7 && status.rms() == .25f && status.matched() == 280 && status.calls() == 100;
    int[] ready = new int[1], wet = new int[2];
    assert status.get(0, ready) == 1 && ready[0] == 1;
    assert status.get(1, wet) == 2 && wet[0] == -1 && wet[1] == 1;
  }
}
