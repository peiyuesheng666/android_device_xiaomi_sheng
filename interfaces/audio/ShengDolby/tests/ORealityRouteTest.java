// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioSystem;
import android.media.AudioManager;

/** Host test for media output routing; run against the platform framework and android.jar. */
public final class ORealityRouteTest {
  private static void expect(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }

  public static void main(String[] args) {
    int[] headphones = {
      AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
      AudioDeviceInfo.TYPE_WIRED_HEADSET,
      AudioDeviceInfo.TYPE_USB_HEADSET,
      AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
      AudioDeviceInfo.TYPE_BLE_HEADSET,
    };
    for (int type : headphones)
      expect(OReality.HEADPHONES.equals(OReality.forOutput(type)),
          "headphone route not selected for device type " + type);
    expect(OReality.SPEAKER.equals(OReality.forOutput(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)),
        "built-in speaker must retain its dedicated calibration");
    expect(OReality.forOutput(AudioDeviceInfo.TYPE_HDMI) == null,
        "unsupported output must not select an unrelated calibration");
    for (int raw : new int[] {AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER,
        AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP})
      expect(OReality.forOutput(OReality.mediaEndpointType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, raw, AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN)) == null,
          "unknown or speaker A2DP sink must not get headphone tuning");
    expect(OReality.HEADPHONES.equals(OReality.forOutput(OReality.mediaEndpointType(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES, AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN))),
        "native Bluetooth headphone classification was lost");
    expect(OReality.isBluetoothHeadphoneClass(
        android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET),
        "wearable headset class was not recognized");
    expect(OReality.isBluetoothHeadphoneClass(
        android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES),
        "headphones class was not recognized");
    expect(!OReality.isBluetoothHeadphoneClass(
        android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER),
        "Bluetooth loudspeaker was misclassified as headphones");
    expect(OReality.HEADPHONES.equals(OReality.forOutput(OReality.mediaEndpointType(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP,
        AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN, true))),
        "Bluetooth class headphone fallback was not selected");
    expect(OReality.forOutput(OReality.mediaEndpointType(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP,
        AudioManager.AUDIO_DEVICE_CATEGORY_SPEAKER, true)) == null,
        "Bluetooth class must not override an explicit speaker category");
    for (int category : new int[] {AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES,
        AudioManager.AUDIO_DEVICE_CATEGORY_SPEAKER, AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN}) {
      int type = OReality.mediaEndpointType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
          AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP, category);
      expect(OReality.HEADPHONES.equals(OReality.forOutput(type))
          == (category == AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES), "generic A2DP category " + category);
    }
    expect(OReality.forOutput(OReality.mediaEndpointType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER, AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES)) == null,
        "explicit A2DP speaker must keep its own route");
    expect(OReality.forOutput(AudioDeviceInfo.TYPE_HEARING_AID) == null, "dedicated assistive route");
    System.out.println("PASS: wired, USB, Bluetooth identified A2DP/BLE headphone routes select HP_MUSIC; speaker and unsupported outputs remain isolated");
  }
}
