// SPDX-License-Identifier: Apache-2.0
#include "selection.h"
#include <cstdio>

int main() {
  using namespace sheng::lhdc;
  // Reconstruct the 48 kHz / 24-bit stereo IE from the reported bitrate fields.
  uint8_t ie[] = {13, 0, 0xff, 0x3a, 5, 0, 0, 0x35, 0x4c, 0x10, 0x12, 0x11, 0, 0};
  auto buds = parse(ie, sizeof(ie), 33033);
  if (!buds || buds->quality != 8 || buds->sample_rate != 48000 ||
      buds->bits_per_sample != 24 || controllerRecord(*buds)[12] != 1) {
    std::puts("FAIL: OnePlus Buds 4 ABR 0x8109");
    return 1;
  }
  unsigned cases = 0;
  constexpr int maxKbps[] = {1000, 400, 500, 900};
  constexpr int minKbps[] = {64, 160, 256, 400};
  struct Mode { int pixel, vendor, kbps; };
  constexpr Mode modes[] = {{9,8,0}, {3,4,256}, {5,5,400}, {6,6,500}, {7,7,900}};
  for (int rate : {0x20, 0x10, 4, 1})
  for (int depth : {4, 2, 1})
  for (int feature : {0, 0x40})
  for (int max = 0; max < 4; ++max)
  for (int min = 0; min < 4; ++min)
  for (auto m : modes) {
    ie[9] = rate;
    ie[10] = depth | (max << 4) | (min << 6);
    ie[12] = feature;
    auto s = parse(ie, sizeof(ie), 0x8000 | m.pixel | (max << 8) | (min << 18));
    bool valid = !m.kbps || (m.kbps >= minKbps[min] && m.kbps <= maxKbps[max]);
    if (bool(s) != valid) return 2;
    if (s) {
      auto r = controllerRecord(*s);
      if (r[6] != m.vendor || r[11] != min || r[12] != max || r[14] != rate ||
          r[15] != depth || r[19] != feature / 64) return 6;
    }
    ++cases;
  }
  ie[9] = 0x10;
  ie[12] = 0;
  ie[10] = 2;
  for (auto bad : {0x8004, 0x8002, 0x8108, 0x4009, 0x8409, 0x18009, 0x100009, -1}) {
    if (parse(ie, sizeof(ie), bad)) return 3;
  }
  if (parse(ie, sizeof(ie)-1, 0x8109)) return 4;
  ie[12] = 1;
  if (parse(ie, sizeof(ie), 0x8109)) return 5;
  std::printf("PASS: Buds 4, %u selection cases, invalid flags and IE\n", cases);
}
