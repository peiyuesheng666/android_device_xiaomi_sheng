/* Copyright (c) 2022 Qualcomm Innovation Center, Inc. All rights reserved. */
package vendor.qti.hardware.bluetooth.audio;

@VintfStability
@Backing(type="byte")
enum LhdcChannelSplitMode {
    UNKNOWN = 0,
    LHDC_CH_SPLIT_NONE = 1,
    LHDC_CH_SPLIT_TWS = 2,
    LHDC_CH_SPLIT_TWS_PLUS = 4,
}
