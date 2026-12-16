// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;

/** Host checks for route gating, wet proof and playback/reopen state boundaries. */
public final class HvsHeadphonesTest {
  private static void expect(boolean value, String message) { if (!value) throw new AssertionError(message); }
  public static void main(String[] args) {
    expect(HvsHeadphones.target(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, false, true, true)
        .equals(RoutedEffect.HISTEN_SPEAKER), "speaker UUID must remain unchanged");
    expect(HvsHeadphones.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, true, true)
        .equals(HvsHeadphones.UUID_HP), "confirmed classic headphones select HVS");
    expect(HvsHeadphones.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, false, true, true) == null,
        "generic A2DP denied");
    expect(HvsHeadphones.target(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, true, true, false) == null,
        "unregistered HVS denied");
    expect(HvsHeadphones.target(AudioDeviceInfo.TYPE_USB_HEADSET, true, true, true).equals(HvsHeadphones.UUID_HP),
        "USB headset insert");
    HvsHeadphones state = new HvsHeadphones(); long[] wet = {0xfffffffEL}; boolean[] play = {true}; int[] ready = {1};
    HvsHeadphones.Reader reader = (key, words) -> { if (key == 0) { words[0]=ready[0]; return 1; }
      if (key == 1) { words[0]=(int)wet[0]; words[1]=(int)(wet[0]>>>32); return 2; } return -1; };
    expect(state.read(reader, () -> play[0]) == HistenStatus.UNAVAILABLE, "baseline is not wet evidence");
    wet[0]=0x1_0000_0001L;
    expect(state.read(reader, () -> play[0]) == HistenStatus.ACTIVE, "64-bit increment across low-word wrap");
    expect(state.read(reader, () -> play[0]) == HistenStatus.UNAVAILABLE, "stalled counter");
    play[0]=false; expect(state.read(reader, () -> play[0]) == HistenStatus.WAITING, "stopped playback");
    play[0]=true; expect(state.read(reader, () -> play[0]) == HistenStatus.UNAVAILABLE, "resume needs new wet evidence");
    wet[0]++; expect(state.read(reader, () -> play[0]) == HistenStatus.ACTIVE, "resumed wet evidence");
    state.reset(); expect(state.read(reader, () -> play[0]) == HistenStatus.UNAVAILABLE, "reopened effect needs fresh wet evidence");
    ready[0]=0; expect(state.read(reader, () -> play[0]) == HistenStatus.UNAVAILABLE, "key0 not ready while playing");
    System.out.println("PASS HVS routing and wet status contract");
  }
}
