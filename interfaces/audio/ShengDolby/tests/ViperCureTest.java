// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;

public final class ViperCureTest {
  static final int BT = AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP;
  static final String A = "FE:DC:BA:98:76:54", B = "12:34:56:78:9A:BC";

  static void expectFailure(Runnable action) {
    try { action.run(); } catch (IllegalStateException | IllegalArgumentException expected) { return; }
    throw new AssertionError("Unexpected acceptance");
  }

  public static void main(String[] args) {
    var ear = new ViperCure.Endpoint(BT, A, 8, 3, 0x418);
    var reconnect = new ViperCure.Endpoint(BT, A, 9, 3, 0);
    var other = new ViperCure.Endpoint(BT, B, 8, 3, 0);
    var ble = new ViperCure.Endpoint(AudioSystem.DEVICE_OUT_BLE_HEADSET, A, 8, 3, 0);
    assert ear.matches(ear) && !ear.matches(reconnect) && !ear.matches(other) && !ear.matches(ble);
    assert ear.preference().equals(reconnect.preference()) && !ear.preference().equals(other.preference());
    assert !ear.preference().equals(ble.preference());
    assert ViperCure.target(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, true, true, null).equals(RoutedEffect.VIPER_SPEAKER);
    assert ViperCure.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, true, ear).equals(ViperCure.UUID_HP);
    assert ViperCure.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, false, ear) == null;
    assert ViperCure.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, true, null) == null;
    assert ViperCure.target(AudioDeviceInfo.TYPE_UNKNOWN, true, true, ear) == null;
    assert ViperCure.supported(AudioSystem.DEVICE_OUT_WIRED_HEADSET, "");
    assert !ViperCure.supported(AudioSystem.DEVICE_OUT_USB_HEADSET, "");
    assert !ViperCure.supported(AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER, A);
    for (String address : new String[]{null, "", "0:1", "FF:FF:FF:FF:FF:FF", "00:00:00:00:00:00", "02:00:00:00:00:00"})
      assert !ViperCure.supported(BT, address);
    assert ViperCure.classification(3, 0) && ViperCure.classification(0, 0x404) && ViperCure.classification(3, 0x418);
    assert !ViperCure.classification(0, 0) && !ViperCure.classification(3, 0x414) && !ViperCure.classification(2, 0x418);
    int[] words = new int[8];
    byte[] bytes = ViperCure.evidence(ear, 0x80000001);
    assert bytes.length == 32;
    ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asIntBuffer().get(words);
    assert Arrays.equals(words, new int[]{1, 0x80000001, 1, 0x80, 3, 0x418, 0xfedcba, 0x987654});
    expectFailure(() -> ViperCure.evidence(ear, 0));
    expectFailure(() -> ViperCure.evidence(ble, 1));

    var registers = new HashMap<Integer, Integer>();
    ViperCure.Reader read = (key, out) -> { out[0] = registers.getOrDefault(key, -1); return 1; };
    ViperCure.Writer write = (key, value) -> { registers.put(key, value); return 0; };
    for (int strength : new int[]{2, 0, 1, 2}) {
      ViperCure.configure(read, write, strength);
      assert ViperCure.matches(read, 65581, 1) && ViperCure.matches(read, 65582, strength);
      ViperCure.configure(read, (key, value) -> { throw new AssertionError("repeated SET"); }, strength);
    }
    expectFailure(() -> ViperCure.configure(read, write, 3));
    expectFailure(() -> ViperCure.configure(read, (k, v) -> -1, 0));
    expectFailure(() -> ViperCure.configure(read, (k, v) -> 0, 0));
    expectFailure(() -> ViperCure.configure((k, v) -> 0, write, 1));
  }
}
