/* Copyright (c) 2022 Qualcomm Innovation Center, Inc. All rights reserved. */
package vendor.qti.hardware.bluetooth.audio;

@VintfStability
@Backing(type="byte")
enum LhdcMaxTargetBitrate {
    MaxTargetBitrate_900kV4_noLimitV5 = 0x00,
    MaxTargetBitrate_500kV4_400kV5 = 0x10,
    MaxTargetBitrate_400kV4_600kV5 = 0x20,
    MaxTargetBitrate_ReservedV4_900kV5 = 0x30,
}
