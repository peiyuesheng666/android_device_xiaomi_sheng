/* Copyright (c) 2022 Qualcomm Innovation Center, Inc. All rights reserved. */
package vendor.qti.hardware.bluetooth.audio;

@VintfStability
@Backing(type="byte")
enum LhdcMinTargetBitrate {
    MinTargetBitrate_defaultV4_noLimitV5 = 0,
    MinTargetBitrate_320kV4_128kV5 = 1,
    MinTargetBitrate_256kV5 = 2,
    MinTargetBitrate_400kV5 = 3,
}
