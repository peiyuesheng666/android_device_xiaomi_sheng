// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

enum HistenStatus {
  NONE, WAITING, UNAVAILABLE, ACTIVE, UNREADABLE, DENIED;

  static HistenStatus read(ToIntFunction<byte[]> readWarmup, BooleanSupplier mediaPlaying) {
    byte[] reply = new byte[Integer.BYTES];
    try {
      if (readWarmup.applyAsInt(reply) != reply.length) return UNREADABLE;
    } catch (SecurityException denied) {
      return DENIED;
    } catch (RuntimeException failure) {
      return UNREADABLE;
    }
    int warm = ByteBuffer.wrap(reply).order(ByteOrder.nativeOrder()).getInt();
    if (warm == 1) return ACTIVE;
    if (warm != 0) return UNREADABLE;
    try {
      return mediaPlaying.getAsBoolean() ? UNAVAILABLE : WAITING;
    } catch (RuntimeException unknownPlayback) {
      return UNAVAILABLE;
    }
  }

  long nextCheckMillis(int attempt) {
    if (this == ACTIVE) return 5000;
    if (this != UNAVAILABLE) return 0;
    switch (attempt) {
      case 0: return 300;
      case 1: return 1000;
      case 2: return 2500;
      default: return 0;
    }
  }
}
