// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceInfo;
import android.media.AudioSystem;
import android.media.AudioManager;
import java.util.UUID;

/** OPPO implementation UUIDs and factory speaker volume table. */
final class OReality {
  private OReality() {}
  static final UUID HEADPHONES = UUID.fromString("fa3eb8d7-a19d-49d5-9ad4-b41d34e06072");
  static final UUID SPEAKER = UUID.fromString("4a61ce36-301b-45e6-92a2-96053c60925f");

  static int mediaEndpointType(int type, int internalType, int category) {
    return mediaEndpointType(type, internalType, category, false);
  }

  static int mediaEndpointType(int type, int internalType, int category,
      boolean bluetoothClassIdentifiesHeadphones) {
    // Android groups headphones, speakers and unknown classic sinks under A2DP.
    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        && internalType != AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES
        && !(internalType == AudioSystem.DEVICE_OUT_BLUETOOTH_A2DP
            && (category == AudioManager.AUDIO_DEVICE_CATEGORY_HEADPHONES
                || (category == AudioManager.AUDIO_DEVICE_CATEGORY_UNKNOWN
                    && bluetoothClassIdentifiesHeadphones))))
      return AudioDeviceInfo.TYPE_UNKNOWN;
    return type;
  }

  static boolean isBluetoothHeadphoneClass(int deviceClass) {
    return deviceClass == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET
        || deviceClass == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES;
  }

  static UUID forOutput(int type) {
    switch (type) {
      case AudioDeviceInfo.TYPE_HDMI:
      case AudioDeviceInfo.TYPE_REMOTE_SUBMIX:
      case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return SPEAKER;
      case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
      case AudioDeviceInfo.TYPE_WIRED_HEADSET:
      case AudioDeviceInfo.TYPE_USB_HEADSET:
      case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
      case AudioDeviceInfo.TYPE_BLE_HEADSET: return HEADPHONES;
      default: return null;
    }
  }

  // OPPO doVolumeLevelSwitch, normal-media table at 0x9a4fc.
  static int volumeLevel(int index, int min, int max) {
    if (max <= min || index < min || index > max)
      throw new IllegalStateException("Invalid media volume range");
    int step = Math.round((index - min) * 16f / (max - min));
    if (step < 4) return 1;
    if (step < 8) return 2;
    if (step < 12) return 3;
    return step < 15 ? 4 : 5;
  }
}
