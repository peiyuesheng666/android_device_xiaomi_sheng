// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "selection.h"
#include <aidl/android/hardware/bluetooth/audio/CodecCapabilities.h>
#include <aidl/android/hardware/bluetooth/audio/CodecConfiguration.h>
#include <aidl/vendor/qti/hardware/bluetooth/audio/classicVendorCapabilities.h>
#include <aidl/vendor/qti/hardware/bluetooth/audio/classicVendorConfiguration.h>
#include <algorithm>

namespace sheng::lhdc {
namespace audio = ::aidl::android::hardware::bluetooth::audio;
namespace qti = ::aidl::vendor::qti::hardware::bluetooth::audio;
using Caps = qti::classicVendorCapabilities;
using Config = qti::classicVendorConfiguration;

template <typename T, typename V>
inline bool includes(const T& values, V value) {
  return std::find(values.begin(), values.end(), value) != values.end();
}

inline std::optional<Caps::LhdcCapabilities> capabilities(const audio::CodecCapabilities& caps) {
  using Union = audio::CodecCapabilities::Capabilities;
  if (caps.codecType != audio::CodecType::VENDOR ||
      caps.capabilities.getTag() != Union::vendorCapabilities) return std::nullopt;
  const auto& holder = caps.capabilities.get<Union::vendorCapabilities>().extension;
  std::optional<Caps> ext;
  if (holder.getParcelable(&ext) != STATUS_OK || !ext ||
      ext->vendorCodecType != qti::VendorCodecType::LHDC ||
      ext->capabilities.getTag() != Caps::CodecSpecific::lhdcCapabilities) return std::nullopt;
  return ext->capabilities.get<Caps::CodecSpecific::lhdcCapabilities>();
}

inline bool configure(const Selection& s, const Caps::LhdcCapabilities& caps,
                      audio::CodecConfiguration& config) {
  Config::LhdcConfiguration c{};
  c.sampleRateHz = s.sample_rate;
  c.bitsPerSample = s.bits_per_sample;
  c.channelMode = qti::LhdcChannelMode::STEREO;
  c.version = qti::LhdcVersion::LHDC_V5;
  c.qualityIndex = static_cast<qti::LhdcQualityIndex>(s.quality);
  c.mode = s.features & 0x40 ? qti::LhdcMode::LL : qti::LhdcMode::HQ;
  c.maxTargetBitrate = static_cast<qti::LhdcMaxTargetBitrate>(s.max_bitrate << 4);
  c.minTargetBitrate = static_cast<qti::LhdcMinTargetBitrate>(s.min_bitrate);
  // OS3 leaves channelSplitMode at zero for V5. The TWS split modes are V2–V4.
  if (!includes(caps.version, c.version) || !includes(caps.sampleRateHz, c.sampleRateHz) ||
      !includes(caps.channelMode, c.channelMode) || !includes(caps.qualityIndex, c.qualityIndex) ||
      !includes(caps.bitsPerSample, c.bitsPerSample) || !includes(caps.mode, c.mode) ||
      !includes(caps.maxTargetBitrate, c.maxTargetBitrate) ||
      !includes(caps.minTargetBitrate, c.minTargetBitrate)) return false;
  Config inner;
  inner.vendorCodecType = qti::VendorCodecType::LHDC;
  inner.config.set<Config::CodecSpecific::lhdcConfig>(c);
  audio::CodecConfiguration::VendorConfiguration vendor;
  vendor.vendorId = 1;
  vendor.codecId = 3;
  if (vendor.codecConfig.setParcelable(inner) != STATUS_OK) return false;
  config.config.set<audio::CodecConfiguration::CodecSpecific::vendorConfig>(vendor);
  config.codecType = audio::CodecType::VENDOR;
  return true;
}
}  // namespace sheng::lhdc
