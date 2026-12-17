// SPDX-License-Identifier: Apache-2.0
#include <aidl/android/hardware/bluetooth/audio/PcmCapabilities.h>
#include <aidl/android/hardware/bluetooth/audio/PcmConfiguration.h>
#include <algorithm>

namespace aidl::android::hardware::bluetooth::audio {
class BluetoothAudioCodecs {
 public:
  static bool IsSoftwarePcmConfigurationValid(const PcmConfiguration&);
  static std::vector<PcmCapabilities> GetSoftwarePcmCapabilities();
};
class ShengAudioPcmAdapter {
 public:
  static bool IsSoftwarePcmConfigurationValid(const PcmConfiguration&);
  static std::vector<PcmCapabilities> GetSoftwarePcmCapabilities();
};
bool ShengAudioPcmAdapter::IsSoftwarePcmConfigurationValid(const PcmConfiguration& cfg) {
  auto validate = BluetoothAudioCodecs::IsSoftwarePcmConfigurationValid;
  if (cfg.sampleRateHz != 192000 || cfg.channelMode != ChannelMode::STEREO ||
      (cfg.bitsPerSample != 24 && cfg.bitsPerSample != 16) || cfg.dataIntervalUs != 0)
    return validate(cfg);
  auto reference = cfg;
  reference.sampleRateHz = 96000;
  return validate(reference);
}
std::vector<PcmCapabilities> ShengAudioPcmAdapter::GetSoftwarePcmCapabilities() {
  auto caps = BluetoothAudioCodecs::GetSoftwarePcmCapabilities();
  for (const auto& c : caps) {
    auto has = [](const auto& v, auto x){return std::find(v.begin(), v.end(), x) != v.end();};
    if (!has(c.sampleRateHz, 96000) || !has(c.channelMode, ChannelMode::STEREO)) continue;
    auto extra = c;
    extra.sampleRateHz = {192000};
    extra.channelMode = {ChannelMode::STEREO};
    extra.bitsPerSample.clear();
    for (auto bits : c.bitsPerSample) if (bits == 16 || bits == 24) extra.bitsPerSample.push_back(bits);
    if (!extra.bitsPerSample.empty()) caps.push_back(extra);
    break;
  }
  return caps;
}
}
