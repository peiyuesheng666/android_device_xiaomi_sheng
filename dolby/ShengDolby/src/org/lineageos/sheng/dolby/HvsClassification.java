// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

/** Worker-owned diagnostic history for one HVS SET value, across handle recreation. */
final class HvsClassification {
  private String lastFailure;
  private int lastType;
  private String lastAddress;

  int write(int value, int type, String address, IntSupplier set, IntSupplier id,
      HvsHeadphones.Reader reader, Consumer<String> log) {
    int status;
    try {
      status = set.getAsInt();
    } catch (RuntimeException ex) {
      observe(value, type, address, "threw=" + ex.getClass().getSimpleName(), id, reader, log);
      throw ex;
    }
    observe(value, type, address, status == 0 ? null : "javaStatus=" + status, id, reader, log);
    return status;
  }

  private void observe(int value, int type, String address, String failure, IntSupplier id,
      HvsHeadphones.Reader reader, Consumer<String> log) {
    if (failure == null && lastFailure == null) return;
    if (failure != null && failure.equals(lastFailure) && type == lastType
        && address.equals(lastAddress)) return;
    lastFailure = failure;
    lastType = type;
    lastAddress = failure == null ? null : address;
    String effectId;
    try {
      effectId = Integer.toString(id.getAsInt());
    } catch (RuntimeException ex) {
      effectId = ex.getClass().getSimpleName();
    }
    // The application route is not the bridge's last native SET_DEVICE mask.
    String suffix = address.length() == 17 ? address.substring(12) : "unknown";
    log.accept("HVS CLASSIFY=" + value + " " + (failure == null ? "javaStatus=0" : failure)
        + " effectId=" + effectId + " appRoute=0x" + Integer.toHexString(type)
        + " addrSuffix=" + suffix + " ready=" + read(reader, 0, 1)
        + " wetBlocks=" + read(reader, 1, 2));
  }

  private static String read(HvsHeadphones.Reader reader, int key, int count) {
    int[] words = new int[count];
    try {
      int received = reader.get(key, words);
      if (received != count) return "GET(" + received + ")";
      if (count == 1) return Integer.toString(words[0]);
      long blocks = ((long) words[1] << 32) | Integer.toUnsignedLong(words[0]);
      return Long.toUnsignedString(blocks);
    } catch (RuntimeException ex) {
      return ex.getClass().getSimpleName();
    }
  }
}
