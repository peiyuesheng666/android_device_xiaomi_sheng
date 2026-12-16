// SPDX-License-Identifier: Apache-2.0
// Diagnostic wire schema reconstructed from the installed sheng ColorOS ABI.
// Not installed or enabled in product builds. Enum semantics require validation.
package vendor.oplus.hardware.a2dp_offload;
@VintfStability
parcelable Lhdcv5Capabilities {
    int[] sampleRateHz;
    byte[] channelMode;
    byte[] bitsPerSample;
    byte[] codecVersion;
    int[] qualityIndex;
    int[] maxQualityIndex;
    int[] minQualityIndex;
    byte[] frameDuration;
    byte[] dataInterval;
    byte[] codecSpecific_1;
    byte[] codecSpecific_2;
    byte[] metaData;
}
