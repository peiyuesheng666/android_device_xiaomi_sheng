// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <optional>

namespace sheng::lhdc {

// The sheng OS3 legacy A2DP start command sends 25 common bytes followed by
// this 45-byte codec record. Other codecs on PixelOS use the standard record.
inline constexpr uint32_t kControllerCodecType = 0x63;
using ControllerRecord = std::array<uint8_t, 45>;

struct Selection {
  int sample_rate;
  int bits_per_sample;
  uint8_t quality;
  uint8_t max_bitrate;
  uint8_t min_bitrate;
  uint8_t features;
  uint8_t sampling_mask;
  uint8_t depth_mask;
};

// Input is the selected AVDTP Media Codec IE, including LOSC and vendor ID.
// Reject capability bitsets and combinations not representable by the stock DSP.
inline std::optional<Selection> parse(const uint8_t* ie, size_t size, int64_t specific1) {
  if (!ie || size < 14 || ie[0] != 13 || ie[1] != 0 || ie[2] != 0xff ||
      ie[3] != 0x3a || ie[4] != 0x05 || ie[5] != 0 || ie[6] != 0 ||
      ie[7] != 0x35 || ie[8] != 0x4c || ie[11] != 0x11) return std::nullopt;
  Selection s{};
  s.sampling_mask = ie[9] & 0x35;
  switch (s.sampling_mask) {
    case 0x20: s.sample_rate = 44100; break;
    case 0x10: s.sample_rate = 48000; break;
    case 0x04: s.sample_rate = 96000; break;
    case 0x01: s.sample_rate = 192000; break;
    default: return std::nullopt;
  }
  s.depth_mask = ie[10] & 7;
  switch (s.depth_mask) {
    case 4: s.bits_per_sample = 16; break;
    case 2: s.bits_per_sample = 24; break;
    case 1: s.bits_per_sample = 32; break;
    default: return std::nullopt;
  }
  // PixelOS mirrors peer limits in bits 8..9 and 18..19 for the UI.
  // Use the negotiated IE for both the DSP and controller, not this copy.
  constexpr int64_t kPeerBitrateFields = (0x30LL << 4) | (0xc0LL << 12);
  s.max_bitrate = (ie[10] >> 4) & 3;
  s.min_bitrate = ie[10] >> 6;
  // Match actual OS3 btaudio_offload_if bitrate slots, not the imported
  // enum labels. Pixel 4 (320k) and 8 (1000k) have no exact fixed slot.
  switch (specific1 & ~kPeerBitrateFields) {
    case 0x8009: s.quality = 8; break;  // ABR, including Buds 4 0x8109
    case 0x8003: s.quality = 4; break;  // 256k
    case 0x8005: s.quality = 5; break;  // 400k
    case 0x8006: s.quality = 6; break;  // 500k
    case 0x8007: s.quality = 7; break;  // 900k
    default: return std::nullopt;
  }
  if (s.quality != 8) {
    constexpr uint8_t kMaxQuality[] = {7, 5, 6, 7};
    if (s.quality > kMaxQuality[s.max_bitrate] ||
        (s.quality == 4 && s.min_bitrate == 3)) return std::nullopt;
  }
  s.features = ie[12];
  // Only ordinary stereo and low-latency stereo are qualified on this vendor ABI.
  // Reject optional media extensions instead of silently dropping them.
  if ((ie[12] & ~0x40) || ie[13]) return std::nullopt;
  return s;
}

inline ControllerRecord controllerRecord(const Selection& s) {
  ControllerRecord out{0x3a, 0x05, 0, 0, 0x35, 0x4c, s.quality, 3, 5};
  out[11] = s.min_bitrate;
  out[12] = s.max_bitrate;
  out[14] = s.sampling_mask;
  out[15] = s.depth_mask;
  out[16] = s.features & 1;
  out[17] = (s.features >> 1) & 1;
  out[18] = (s.features >> 2) & 1;
  out[19] = (s.features >> 6) & 1;
  out[20] = (s.features >> 7) & 1;
  out[21] = (s.features >> 3) & 1;
  return out;
}

}  // namespace sheng::lhdc
