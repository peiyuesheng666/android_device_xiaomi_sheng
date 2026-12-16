// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioDeviceAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioSystem;
import java.util.List;

final class CastMediaRoute {
  private CastMediaRoute() {}

  static boolean wired(int type) {
    return type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        || type == AudioDeviceInfo.TYPE_USB_HEADSET;
  }

  static AudioDeviceAttributes select(List<AudioDeviceAttributes> outputs) {
    AudioDeviceAttributes local = null, cast = null;
    for (AudioDeviceAttributes device : outputs) {
      if (device.getRole() != AudioDeviceAttributes.ROLE_OUTPUT) return null;
      if (device.getType() == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) {
        if (cast != null || device.getInternalType() != AudioSystem.DEVICE_OUT_REMOTE_SUBMIX
            || !"0".equals(device.getAddress())) return null;
        cast = device;
      } else {
        if (local != null) return null;
        local = device;
      }
    }
    return local != null ? local : cast;
  }
}
