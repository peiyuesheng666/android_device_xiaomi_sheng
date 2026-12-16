// SPDX-License-Identifier: Apache-2.0
// Exercise the real provider capability and configuration parcel ABI under bionic.
#include "../../offload.h"
#include <aidl/android/hardware/bluetooth/audio/SessionType.h>
#include <cstdio>
#include <unistd.h>

namespace aidl::android::hardware::bluetooth::audio {
class BluetoothAudioCodecs {
 public:
  static bool IsOffloadCodecConfigurationValid(const SessionType&, const CodecConfiguration&);
};
}
extern "C" void _start() {
  using namespace sheng::lhdc;
  uint8_t bytes[1024];
  auto n = read(0, bytes, sizeof(bytes));
  ndk::ScopedAParcel p(AParcel_create());
  audio::CodecCapabilities outer;
  if (n <= 0 || AParcel_unmarshal(p.get(), bytes, n) || AParcel_setDataPosition(p.get(), 0) ||
      outer.readFromParcel(p.get()) || AParcel_getDataPosition(p.get()) != n) _exit(1);
  auto caps = capabilities(outer);
  if (!caps) _exit(2);
  // A selected 48 kHz / 24-bit / HQ V5 fixture, including the source's ABR setting.
  uint8_t ie[] = {13, 0, 0xff, 0x3a, 5, 0, 0, 0x35, 0x4c, 0x10, 2, 0x11, 0, 0};
  const auto s = parse(ie, sizeof(ie), 0x8009);
  if (!s || s->sample_rate != 48000 || s->bits_per_sample != 24) _exit(3);
  const ControllerRecord expected{0x3a, 5, 0, 0, 0x35, 0x4c, 8, 3, 5, 0, 0, 0, 0, 0, 0x10, 2};
  if (controllerRecord(*s) != expected) _exit(4);
  audio::CodecConfiguration c;
  c.peerMtu = 663;
  c.encodedAudioBitrate = 0;
  if (!configure(*s, *caps, c)) _exit(5);
  // Cross the parcel boundary: the vendor reader must see the exact serialized object.
  ndk::ScopedAParcel wire(AParcel_create());
  audio::CodecConfiguration received;
  if (c.writeToParcel(wire.get()) || AParcel_setDataPosition(wire.get(), 0) ||
      received.readFromParcel(wire.get())) _exit(6);
  if (!audio::BluetoothAudioCodecs::IsOffloadCodecConfigurationValid(
          audio::SessionType::A2DP_HARDWARE_OFFLOAD_ENCODING_DATAPATH, received)) _exit(7);
  for (const auto mask : {0x10, 0x04, 0x01}) {
    ie[9] = mask;
    auto rate = parse(ie, sizeof(ie), 0x8009);
    audio::CodecConfiguration candidate;
    if (!rate || !configure(*rate, *caps, candidate)) _exit(20);
    if (!audio::BluetoothAudioCodecs::IsOffloadCodecConfigurationValid(
         audio::SessionType::A2DP_HARDWARE_OFFLOAD_ENCODING_DATAPATH, candidate)) _exit(21);
    dprintf(1, "QTI validator accepted LHDC V5 %d Hz / %d bit\n",rate->sample_rate,rate->bits_per_sample);
  }
  caps->version.clear();
  if (configure(*s, *caps, c) || parse(ie, sizeof(ie) - 1, 0x8009)) _exit(8);
  ie[9] = 0x30;
  if (parse(ie, sizeof(ie), 0x8009)) _exit(9);
  dprintf(1, "OS3 vendor configuration accepted for V5 48000/24 ABR; negative cases passed\n");
  _exit(0);
}
