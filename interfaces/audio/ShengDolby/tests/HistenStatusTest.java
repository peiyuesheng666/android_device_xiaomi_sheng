// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

/** Host test. Compile with HistenStatus.java and run this class with java. */
public final class HistenStatusTest {
  private static void expect(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
  }

  private static ToIntFunction<byte[]> reply(int value, int size) {
    return out -> {
      expect(Integer.BYTES, out.length);
      ByteBuffer.wrap(out).order(ByteOrder.nativeOrder()).putInt(value);
      return size;
    };
  }

  public static void main(String[] args) {
    BooleanSupplier idle = () -> false;
    BooleanSupplier playing = () -> true;
    BooleanSupplier unknown = () -> { throw new SecurityException(); };
    expect(HistenStatus.WAITING, HistenStatus.read(reply(0, 4), idle));
    expect(HistenStatus.UNAVAILABLE, HistenStatus.read(reply(0, 4), playing));
    expect(HistenStatus.ACTIVE, HistenStatus.read(reply(1, 4), unknown));
    expect(HistenStatus.UNAVAILABLE, HistenStatus.read(reply(0, 4), unknown));
    for (int size : new int[] {-5, -1, 0, 1, 2, 3, 5, 8})
      expect(HistenStatus.UNREADABLE, HistenStatus.read(reply(1, size), playing));
    for (int invalid : new int[] {-1, 2, 256})
      expect(HistenStatus.UNREADABLE, HistenStatus.read(reply(invalid, 4), playing));
    expect(HistenStatus.DENIED, HistenStatus.read(b -> { throw new SecurityException(); }, idle));
    expect(HistenStatus.UNREADABLE, HistenStatus.read(b -> { throw new IllegalStateException(); }, idle));
    expect(5000L, HistenStatus.ACTIVE.nextCheckMillis(0));
    for (HistenStatus status : new HistenStatus[] {HistenStatus.WAITING, HistenStatus.DENIED,
        HistenStatus.UNREADABLE, HistenStatus.NONE}) expect(0L, status.nextCheckMillis(0));
    long[] backoff = {300, 1000, 2500, 0, 0};
    for (int i = 0; i < backoff.length; i++) expect(backoff[i], HistenStatus.UNAVAILABLE.nextCheckMillis(i));
    System.out.println("PASS Histen exact native int32 readback, idle/playback/dropout states, permission and transport errors, retry limits");
  }
}
