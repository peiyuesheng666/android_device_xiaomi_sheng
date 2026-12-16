// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** One HVS listening interval. A new handle or a playback break needs fresh wet evidence. */
final class HvsHeadphones {
  static final UUID UUID_HP = UUID.fromString("7aa3b182-1e54-5c1c-b614-c42db46e3aa8");
  static final int CLASSIFY = 0x53485048;
  // filteredType already includes the active address's system category / Bluetooth class check.
  static UUID target(int filteredType, boolean identifiedEndpoint, boolean speaker, boolean phones) {
    if ((filteredType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
        filteredType == AudioDeviceInfo.TYPE_REMOTE_SUBMIX || filteredType == AudioDeviceInfo.TYPE_HDMI) && speaker) return RoutedEffect.HISTEN_SPEAKER;
    if ((filteredType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || CastMediaRoute.wired(filteredType))
        && identifiedEndpoint && phones) return UUID_HP;
    return null;
  }

  interface Reader { int get(int key, int[] words); }
  private boolean sampled;
  private long lastWet;

  void reset() { sampled = false; }

  HistenStatus read(Reader reader, BooleanSupplier playing) {
    try {
      if (!playing.getAsBoolean()) {
        reset();
        return HistenStatus.WAITING;
      }
      int[] ready = new int[1];
      int[] counter = new int[2];
      if (reader.get(0, ready) != 1 || ready[0] != 1 || reader.get(1, counter) != 2) {
        reset();
        return HistenStatus.UNAVAILABLE;
      }
      long wet = ((long) counter[1] << 32) | Integer.toUnsignedLong(counter[0]);
      boolean advanced = sampled && Long.compareUnsigned(wet, lastWet) > 0;
      sampled = true;
      lastWet = wet;
      return advanced ? HistenStatus.ACTIVE : HistenStatus.UNAVAILABLE;
    } catch (RuntimeException failure) {
      reset();
      return HistenStatus.UNAVAILABLE;
    }
  }
}
