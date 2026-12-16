// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;

/** Commands to the underlying device-patch effect. An empty proxy returns zero bytes. */
final class HvsDevice {
  static final UUID UUID_HP = UUID.fromString("ac973391-fe3b-4fda-a36d-88e76949d2ab");
  interface Command { int run(int code, byte[] request, byte[] reply); }
  private static ByteBuffer buffer(int size) {
    return ByteBuffer.allocate(size).order(ByteOrder.nativeOrder());
  }
  static int classify(Command command, int value) {
    ByteBuffer request = buffer(20);
    request.putInt(0).putInt(4).putInt(4).putInt(HvsHeadphones.CLASSIFY).putInt(value);
    ByteBuffer reply = buffer(4);
    int bytes = command.run(5 /* EFFECT_CMD_SET_PARAM */, request.array(), reply.array());
    return bytes == 4 ? reply.getInt(0) : bytes < 0 ? bytes : -1;
  }
  record Snapshot(int grant, int ready, int low, int high, float rms, int matched, int calls) {
    int get(int key, int[] words) {
      if (key == 0 && words.length == 1) { words[0] = ready; return 1; }
      if (key == 1 && words.length == 2) { words[0] = low; words[1] = high; return 2; }
      return -1;
    }
  }
  static Snapshot read(Command command) {
    ByteBuffer request = buffer(16);
    request.putInt(0).putInt(4).putInt(28).putInt(2);
    ByteBuffer reply = buffer(44);
    if (command.run(8 /* EFFECT_CMD_GET_PARAM */, request.array(), reply.array()) != reply.capacity()
        || reply.getInt() != 0 || reply.getInt() != 4 || reply.getInt() != 28 || reply.getInt() != 2)
      return null;
    return new Snapshot(reply.getInt(), reply.getInt(), reply.getInt(), reply.getInt(),
        reply.getFloat(), reply.getInt(), reply.getInt());
  }
}
