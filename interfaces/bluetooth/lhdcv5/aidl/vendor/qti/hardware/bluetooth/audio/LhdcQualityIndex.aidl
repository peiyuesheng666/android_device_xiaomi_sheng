/* Copyright (c) 2022 Qualcomm Innovation Center, Inc. All rights reserved. */
package vendor.qti.hardware.bluetooth.audio;

@VintfStability
@Backing(type="byte")
enum LhdcQualityIndex {
    UNKNOWN = 0,
    QUALITY_ABR = 4,
    QUALITY_LOW = 5,
    QUALITY_MID = 6,
    QUALITY_HIGH = 7,
    QUALITY_LOW4 = 8,
}
