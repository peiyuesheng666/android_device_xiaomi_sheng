# SPDX-License-Identifier: Apache-2.0
$(call soong_config_set, sheng, rom, pixelos)
$(call inherit-product, device/xiaomi/sheng/dual-abi.mk)
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base.mk)

TARGET_EXCLUDES_AUDIOFX := true
TARGET_SCREEN_WIDTH := 3048
TARGET_SCREEN_HEIGHT := 2032
$(call inherit-product, vendor/custom/config/common_full_tablet_wifionly.mk)

# Install the headphone programs during post-fs-data, before class hal starts.
PRODUCT_PACKAGES += sheng-bose-import

PRODUCT_PACKAGES += \
    sheng_harman_speaker_forte \
    sheng_harman_speaker_bank \
    sheng_harman_headphone_bank

# DMS reads its speaker tuning from ODM on sheng.
PRODUCT_COPY_FILES += \
    device/xiaomi/sheng/configs/audio/dax-default.xml:$(TARGET_COPY_OUT_ODM)/etc/dolby/dax-default.xml

# The stock THP opens a single path. Recovery keeps its original regular file.
PRODUCT_PACKAGES += sheng_thp_active_config
PRODUCT_COPY_FILES += \
    device/xiaomi/sheng/configs/touch/n81a_nova_thp_config.ini:$(TARGET_COPY_OUT_ODM)/firmware/n81a_nova_thp_p81c.ini \
    device/xiaomi/sheng/configs/touch/n81a_nova_thp_m80p.ini:$(TARGET_COPY_OUT_ODM)/firmware/n81a_nova_thp_m80p.ini

$(call inherit-product, device/xiaomi/sheng/device.mk)

# Match the permissions requested by PixelOS's prebuilt product Clock.
PRODUCT_COPY_FILES += \
    device/xiaomi/sheng/configs/permissions/privapp-permissions-sheng-pixelos.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/permissions/privapp-permissions-sheng-pixelos.xml

# Apply the board attention service after the Pixel product overlays.
PRODUCT_PACKAGES += ShengAttentionOverlay

# Match Sense enrollment's camera preview to this tablet's natural landscape.
PRODUCT_PACKAGES += ParanoidSenseResOverlaySheng

# Use the standard CameraX controls and capture orientation.
PRODUCT_PACKAGES += ShengPixelAperture

# Apply identity and policy to this product rather than inheriting base defaults.
include device/xiaomi/sheng/product-common.mk
PRODUCT_NAME := custom_sheng

# Keep HAL manifest enforcement for the sheng kernel with a non-GKI release string.
PRODUCT_OTA_ENFORCE_VINTF_KERNEL_REQUIREMENTS := false

# Do not resolve unrelated local PBAM00 modules in this sheng product.
# Blueprint supports negative roots; missing sheng dependencies still fail.
PRODUCT_SOURCE_ROOT_DIRS += -device/oppo/PBAM00/ -vendor/oppo/PBAM00/
