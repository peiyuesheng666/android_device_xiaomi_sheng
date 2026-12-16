// SPDX-License-Identifier: Apache-2.0
package org.lineageos.sheng.dolby;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioPlaybackConfiguration;
import java.util.List;

final class DolbyEqRoute {
  static int session(AudioDeviceInfo output, List<AudioPlaybackConfiguration> players) {
    if (!output.isSink() || output.getId() <= 0) return -1;
    boolean speaker = output.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    int session = -1;
    for (AudioPlaybackConfiguration player : players) {
      if (!player.isActive() || player.getAudioAttributes().getUsage() != AudioAttributes.USAGE_MEDIA)
        continue;
      var sinks = player.getAudioDeviceInfos();
      if (sinks.size() != 1 || sinks.get(0).getId() != output.getId()) return -1;
      if (!speaker) {
        int id = player.getSessionId();
        if (id <= 0 || (session > 0 && session != id)) return -1;
        session = id;
      }
    }
    return speaker ? 0 : session;
  }
}
