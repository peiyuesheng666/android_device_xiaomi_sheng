LOCAL_PATH := device/xiaomi/sheng
# Adapted for sheng from the official LineageOS common product.
#
# Copyright (C) 2024-2026 The LineageOS Project
#
# SPDX-License-Identifier: Apache-2.0
#

# Add common definitions for Qualcomm
$(call inherit-product, hardware/qcom-caf/common/common.mk)

# sheng uses the SM8550 CAF BSP; these legacy AOSP Qualcomm namespaces
# reference interfaces removed from Android 17 and are not this board's HALs.
PRODUCT_SOURCE_ROOT_DIRS += \
    -hardware/qcom/sdm845 \
    -hardware/qcom/sm7250 \
    -hardware/qcom/sm8150

# Setup dalvik vm configs
$(call inherit-product, frameworks/native/build/phone-xhdpi-6144-dalvik-heap.mk)

# A/B
$(call inherit-product, $(SRC_TARGET_DIR)/product/virtual_ab_ota/launch_with_vendor_ramdisk.mk)

AB_OTA_POSTINSTALL_CONFIG += \
    RUN_POSTINSTALL_system=true \
    POSTINSTALL_PATH_system=system/bin/otapreopt_script \
    FILESYSTEM_TYPE_system=ext4 \
    POSTINSTALL_OPTIONAL_system=true

AB_OTA_POSTINSTALL_CONFIG += \
    RUN_POSTINSTALL_vendor=true \
    POSTINSTALL_PATH_vendor=bin/checkpoint_gc \
    FILESYSTEM_TYPE_vendor=erofs \
    POSTINSTALL_OPTIONAL_vendor=true

PRODUCT_PACKAGES += \
    otapreopt_script \
    checkpoint_gc

# Audio
PRODUCT_PACKAGES += \
    android.hardware.audio@7.1-impl \
    android.hardware.audio.effect@7.0-impl \
    audio.primary.default \
    audio.r_submix.default \
    libtinycompress \
    libar-pal \
    libshengapeextractor

PRODUCT_PACKAGES += \
    android.hardware.soundtrigger@2.2-impl \
    android.hardware.soundtrigger@2.3-impl

PRODUCT_PACKAGES += \
    audioadsprpcd \
    android.hardware.audio.service \
    audio.primary.kalama \
    audio.primary.sheng \
    sound_trigger.primary.kalama \
    libagm_compress_plugin \
    libagm_mixer_plugin \
    libagm_pcm_plugin \
    libagmclient \
    libaudiochargerlistener \
    libbatterylistener \
    libfmpal \
    libhfp_pal \
    libsndcardparser \
    libpalclient \
    libqcompostprocbundle \
    libqcomvisualizer \
    libqcomvoiceprocessing \
    libvolumelistener

$(call soong_config_set, android_hardware_audio, run_64bit, true)

PRODUCT_COPY_FILES += \
    frameworks/av/services/audiopolicy/config/a2dp_audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/a2dp_audio_policy_configuration.xml \
    frameworks/av/services/audiopolicy/config/default_volume_tables.xml:$(TARGET_COPY_OUT_VENDOR)/etc/default_volume_tables.xml \
    frameworks/av/services/audiopolicy/config/r_submix_audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/r_submix_audio_policy_configuration.xml \
    frameworks/av/services/audiopolicy/config/usb_audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/usb_audio_policy_configuration.xml

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.audio.low_latency.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.audio.low_latency.xml \
    frameworks/native/data/etc/android.hardware.audio.pro.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.audio.pro.xml \
    frameworks/native/data/etc/android.software.midi.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.midi.xml \
    frameworks/native/data/etc/android.software.sip.voip.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.sip.voip.xml

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/audio/audio_cloud_control_white_list.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio_cloud_control_white_list.xml \
    $(LOCAL_PATH)/configs/audio/audio_policy_volumes.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio_policy_volumes.xml \
    $(LOCAL_PATH)/configs/audio/usecaseKvManager.xml:$(TARGET_COPY_OUT_VENDOR)/etc/usecaseKvManager.xml \
    $(LOCAL_PATH)/configs/audio/sku_kalama/adsp_sleep_monitor.conf:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/adsp_sleep_monitor.conf \
    $(LOCAL_PATH)/configs/audio/sku_kalama/audio_effects.conf:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/audio_effects.conf \
    $(LOCAL_PATH)/configs/audio/sku_kalama/audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/audio_policy_configuration.xml

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/audio/bluetooth_qti_audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/bluetooth_qti_audio_policy_configuration.xml \
    hardware/qcom-caf/sm8550/audio/primary-hal/configs/common/bluetooth_qti_hearing_aid_audio_policy_configuration.xml:$(TARGET_COPY_OUT_VENDOR)/etc/bluetooth_qti_hearing_aid_audio_policy_configuration.xml \
    hardware/qcom-caf/sm8550/audio/primary-hal/configs/common/codec2/media_codecs_c2_audio.xml:$(TARGET_COPY_OUT_VENDOR)/etc/media_codecs_c2_audio_base.xml \
    $(LOCAL_PATH)/configs/audio/media_codecs_c2_audio.xml:$(TARGET_COPY_OUT_VENDOR)/etc/media_codecs_c2_audio.xml \
    hardware/qcom-caf/sm8550/audio/primary-hal/configs/common/codec2/service/1.0/c2audio.vendor.base-arm64.policy:$(TARGET_COPY_OUT_VENDOR)/etc/seccomp_policy/c2audio.vendor.base-arm64.policy \
    hardware/qcom-caf/sm8550/audio/primary-hal/configs/common/codec2/service/1.0/c2audio.vendor.ext-arm64.policy:$(TARGET_COPY_OUT_VENDOR)/etc/seccomp_policy/c2audio.vendor.ext-arm64.policy \
    device/xiaomi/sheng/configs/audio/card-defs.xml:$(TARGET_COPY_OUT_VENDOR)/etc/card-defs.xml \
    $(LOCAL_PATH)/configs/audio/sku_kalama/audio_effects.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/audio_effects.xml \
    device/xiaomi/sheng/configs/audio/microphone_characteristics.xml:$(TARGET_COPY_OUT_VENDOR)/etc/microphone_characteristics.xml

# Bluetooth
PRODUCT_PACKAGES += \
    audio.bluetooth.default \
    libbluetooth_audio_session

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.bluetooth.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.bluetooth.xml \
    frameworks/native/data/etc/android.hardware.bluetooth_le.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.bluetooth_le.xml

PRODUCT_PACKAGES += \
    lib_bt_aptx \
    lib_bt_ble \
    lib_bt_bundle

# Boot control
PRODUCT_PACKAGES += \
    android.hardware.boot-service.qti \
    android.hardware.boot-service.qti.recovery

# Camera
$(call soong_config_set_bool,camera,override_format_from_reserved,true)

PRODUCT_PACKAGES += \
    camera.sheng \
    libcamxexternalformatutils \
    sheng_aon_front_vendor_symlink

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.camera.concurrent.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.camera.concurrent.xml \
    frameworks/native/data/etc/android.hardware.camera.flash-autofocus.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.camera.flash-autofocus.xml \
    frameworks/native/data/etc/android.hardware.camera.front.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.camera.front.xml \
    frameworks/native/data/etc/android.hardware.camera.full.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.camera.full.xml \
    frameworks/native/data/etc/android.hardware.camera.raw.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.camera.raw.xml

# Camera Extensions permissions
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/permissions/camerax-vendor-extensions.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/camerax-vendor-extensions.xml

# Device-specific foreground policies for SurfaceFlinger and RenderEngine.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/rootdir/etc/task_profiles.json:$(TARGET_COPY_OUT_VENDOR)/etc/task_profiles.json

# Display
$(call inherit-product, device/xiaomi/sheng/interfaces/compat/adreno32/product.mk)
PRODUCT_PACKAGES += \
    sheng_snapdragon_color_libs_config

PRODUCT_PACKAGES += \
    android.hardware.graphics.mapper@4.0-impl-qti-display-sheng \
    vendor.qti.hardware.display.demura-service \
    vendor.qti.hardware.display.allocator-service-sheng \
    vendor.qti.hardware.display.composer-service-sheng

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/display/displayconfig/display_id_4630947038039379843.xml:$(TARGET_COPY_OUT_VENDOR)/etc/displayconfig/display_id_4630947038039379843.xml

# Dolby
PRODUCT_PACKAGES += \
    ShengDolby \
    libshgdolby_foundation \
    libsheng_audio_vndk33

# Stock sheng MiSound and its private VNDK 33 message ABI.
PRODUCT_PACKAGES += libsheng_misoundfx

# Stationary OReality playback uses the original c17 speaker and Bluetooth profiles.
PRODUCT_PACKAGES += libsheng_oppo_spatializer_effect
PRODUCT_COPY_FILES += $(LOCAL_PATH)/interfaces/compat/oppospatial/headphones/assets/HP_MUSIC_BLUETOOTH.bin:$(TARGET_COPY_OUT_ODM)/etc/spatializer/HP_MUSIC_BLUETOOTH.bin
PRODUCT_COPY_FILES += $(call find-copy-subdir-files,*.bin,$(LOCAL_PATH)/interfaces/compat/oppospatial/assets,$(TARGET_COPY_OUT_ODM)/etc/spatializer)

# OReality speaker insert and volume-dependent music tuning.
PRODUCT_PACKAGES += libsheng_oreality_speaker_effect \
    sheng_oppo_speaker_music_1 \
    sheng_oppo_speaker_music_2 \
    sheng_oppo_speaker_music_3 \
    sheng_oppo_speaker_music_4 \
    sheng_oppo_speaker_music_5

# OReality headphone playback and its stock AudioX tuning.
PRODUCT_PACKAGES += \
    libsheng_oreality_effect \
    libsheng_oppo_audiox \
    sheng_oppo_oreality_music \
    sheng_oppo_room_music

# DRM
PRODUCT_PACKAGES += \
    android.hardware.drm-service.clearkey

# Dynamic partitions
PRODUCT_USE_DYNAMIC_PARTITIONS := true

# Fastbootd
PRODUCT_PACKAGES += \
    fastbootd

# Fingerprint
PRODUCT_PACKAGES += \
    android.hardware.biometrics.fingerprint-service.xiaomi \
    sheng_fingerprint_fpc_default_symlink

# Source-owned native IFace/ISession backend. Native Settings and Keyguard own
# enrollment and authentication; the RGB engine is CONVENIENCE, not STRONG.
PRODUCT_PACKAGES += \
    ShengFaceUnlock \
    sheng-face-retired-fragment \
    sheng-miface-retired-fragment

# Retire the failed hardware enrollment path, including residual OTA payloads.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/interfaces/biometrics/systemface/retired/face-service.rc:$(TARGET_COPY_OUT_ODM)/etc/init/android.hardware.biometrics.face-aidl-service.rc \
    $(LOCAL_PATH)/interfaces/biometrics/systemface/retired/face-service.rc:$(TARGET_COPY_OUT_ODM)/etc/init/vendor.xiaomi.hardware.miface@1.0-service.rc \
    $(LOCAL_PATH)/interfaces/biometrics/systemface/native/permissions.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.biometrics.face.xml

ifeq ($(TARGET_HAS_UDFPS),true)
PRODUCT_PACKAGES += \
    FrameworkResOverlayUdfps

PRODUCT_VENDOR_PROPERTIES += \
    ro.vendor.sensors.xiaomi.udfps=true
endif

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.fingerprint.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.fingerprint.xml

# Graphics
PRODUCT_PACKAGES += \
    gralloc.default

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.opengles.aep.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.opengles.aep.xml \
    frameworks/native/data/etc/android.hardware.vulkan.compute-0.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.vulkan.compute-0.xml \
    frameworks/native/data/etc/android.hardware.vulkan.level-1.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.vulkan.level-1.xml \
    frameworks/native/data/etc/android.hardware.vulkan.version-1_1.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.vulkan.version-1_1.xml \
    frameworks/native/data/etc/android.hardware.vulkan.version-1_3.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.vulkan.version-1_3.xml \
    frameworks/native/data/etc/android.software.opengles.deqp.level-2022-03-01.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.opengles.deqp.level.xml \
    frameworks/native/data/etc/android.software.vulkan.deqp.level-2022-03-01.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.vulkan.deqp.level.xml

# Health
PRODUCT_PACKAGES += \
    android.hardware.health-service.qti \
    android.hardware.health-service.sheng \
    android.hardware.health-service.qti_recovery

# IFAA
PRODUCT_PACKAGES += \
    IFAAService

# Init
PRODUCT_PACKAGES += \
    init.qcom.rc \
    init.qti.kernel.rc \
    init.target.rc \
    init.qcom.factory.rc \
    init.sm8550.rc \
    init.recovery.qcom.rc

PRODUCT_PACKAGES += \
    init.class_main.sh \
    init.kernel.post_boot-kalama.sh \
    init.kernel.post_boot.sh \
    init.qcom.class_core.sh \
    init.qcom.early_boot.sh \
    init.qcom.post_boot.sh \
    init.qcom.sh \
    init.qti.kernel.sh \
    init.qti.write.sh \
    system_dlkm_modprobe.sh \
    vendor_modprobe.sh

# IPA
PRODUCT_PACKAGES += \
    ipacm \
    IPACM_Filter_cfg.xml \
    IPACM_cfg.xml

# Lineage Health
$(call soong_config_set_bool,lineage_health,charging_control_supports_bypass,false)

PRODUCT_PACKAGES += \
    vendor.lineage.health-service.default

# Network
PRODUCT_PACKAGES += \
    libnetfilter_conntrack \
    libnfnetlink

# Stock Wi-Fi network location provider and device-owned configuration.
# Keep the standard fused provider and runtime provider discovery unchanged.
PRODUCT_PACKAGES += \
    ShengMetokNLP \
    privapp-permissions-sheng-location \
    ShengLocationOverlay

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/interfaces/location/sysconfig/sheng-location.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/sysconfig/sheng-location.xml \
    $(LOCAL_PATH)/interfaces/location/permissions/default-permissions-sheng-location.xml:$(TARGET_COPY_OUT_PRODUCT)/etc/default-permissions/default-permissions-sheng-location.xml

# Large-screen window compatibility (upstream DeviceConfig bootstrap).
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/device-config-defaults:$(TARGET_COPY_OUT_SYSTEM)/etc/device-config-defaults

# Overlay
# Keep the upstream SystemUI APK: output transforms were withdrawn by the user.

PRODUCT_PACKAGES += \
    FrameworkResOverlaySheng \
    NetworkStackResOverlaySheng \
    SystemUIResOverlaySheng \
    SettingsProviderResOverlaySheng \
    SettingsResOverlaySheng \
    WifiResOverlaySheng

# The Lineage platform resource package is absent from PixelOS.
ifneq ($(wildcard lineage-sdk/Android.bp),)
PRODUCT_PACKAGES += \
    LineageResOverlaySheng
endif

# Partitions
PRODUCT_PACKAGES += \
    vendor_bt_firmware_mountpoint \
    vendor_dsp_mountpoint \
    vendor_firmware_mnt_mountpoint

# Power
PRODUCT_PACKAGES += \
    android.hardware.power-service.lineage-libperfmgr

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/power/powerhint.json:$(TARGET_COPY_OUT_VENDOR)/etc/powerhint.json

# PSI
PRODUCT_PACKAGES += \
    libpsi

# Recovery starts the optional oops logger after storage coldboot.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/rootdir/recovery/hardware.sh:recovery/root/system/bin/sheng-recovery-hardware \
    $(LOCAL_PATH)/rootdir/recovery/usb-readiness.sh:recovery/root/system/bin/sheng-recovery-usb-readiness \
    $(LOCAL_PATH)/rootdir/recovery/usb-bind.sh:recovery/root/system/bin/sheng-recovery-usb-bind \
    $(LOCAL_PATH)/rootdir/recovery/init.recovery.sheng-usb-bind.rc:recovery/root/system/etc/init/init.recovery.sheng-usb-bind.rc \
    $(LOCAL_PATH)/rootdir/recovery/init.recovery.sheng-late-modules.rc:recovery/root/system/etc/init/init.recovery.sheng-late-modules.rc \
    $(LOCAL_PATH)/rootdir/recovery/late-modules.sh:recovery/root/system/bin/sheng-recovery-late-modules

# Recovery touch processing uses the same stock inputs as accepted r59.
PRODUCT_PACKAGES += \
    sheng-recovery-touch-runtime \
    libsheng_recovery_touchsensor \
    libsheng_recovery_tensorflowlite_touch
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/rootdir/recovery/touch.sh:recovery/root/system/bin/sheng-recovery-touch \
    $(foreach f,film_model.tflite water_check.tflite glove_model.tflite,vendor/xiaomi/sheng/proprietary/odm/firmware/$(f):recovery/root/vendor/odm/firmware/$(f))

# QSPA
PRODUCT_PACKAGES += \
    vendor.qti.qspa-service

# Security
PRODUCT_PACKAGES += \
    android.hardware.hardware_keystore.xml

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.keystore.app_attest_key.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.keystore.app_attest_key.xml \
    frameworks/native/data/etc/android.software.device_id_attestation.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.device_id_attestation.xml \
    frameworks/native/data/etc/android.software.verified_boot.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.verified_boot.xml

# Sensors
PRODUCT_PACKAGES += \
    android.hardware.sensors-service.sheng-multihal \
    sensors.dynamic_sensor_hal \
    sensors.xiaomi.v2

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/sensors/hals.conf:$(TARGET_COPY_OUT_ODM)/etc/sensors/hals.conf

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.sensor.dynamic.head_tracker.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.dynamic.head_tracker.xml \
    frameworks/native/data/etc/android.hardware.sensor.accelerometer.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.accelerometer.xml \
    frameworks/native/data/etc/android.hardware.sensor.compass.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.compass.xml \
    frameworks/native/data/etc/android.hardware.sensor.gyroscope.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.gyroscope.xml \
    frameworks/native/data/etc/android.hardware.sensor.light.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.light.xml \
    frameworks/native/data/etc/android.hardware.sensor.proximity.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.proximity.xml \
    frameworks/native/data/etc/android.hardware.sensor.stepcounter.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.stepcounter.xml \
    frameworks/native/data/etc/android.hardware.sensor.stepdetector.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/sku_kalama/android.hardware.sensor.stepdetector.xml

# Shipping API level
BOARD_SHIPPING_API_LEVEL := 33
PRODUCT_SHIPPING_API_LEVEL := 34

# Soong namespaces
PRODUCT_SOONG_NAMESPACES += \
    $(LOCAL_PATH) \
    hardware/google/interfaces \
    hardware/google/pixel/power-libperfmgr \
    hardware/lineage/interfaces/power-libperfmgr \
    hardware/xiaomi \
    vendor/qcom/opensource/usb/etc

# Thermal
PRODUCT_PACKAGES += ShengBatteryModes
# Stock mi_thermald map and cooling devices, paired with the ODM profiles.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/thermal/thermal-map.conf:$(TARGET_COPY_OUT_VENDOR)/etc/thermal-map.conf \
    $(LOCAL_PATH)/configs/thermal/thermald-devices.conf:$(TARGET_COPY_OUT_VENDOR)/etc/thermald-devices.conf

PRODUCT_PACKAGES += \
    android.hardware.thermal-service.qti

# Touchscreen
PRODUCT_PACKAGES += \
    vendor.lineage.touch-service.sheng

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.touchscreen.multitouch.jazzhand.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.touchscreen.multitouch.jazzhand.xml

# Ueventd
PRODUCT_PACKAGES += \
    ueventd.qcom.rc \
    ueventd-odm.rc

# Update engine
PRODUCT_PACKAGES += \
    update_engine \
    update_engine_sideload \
    update_verifier

# USB
PRODUCT_PACKAGES += \
    android.hardware.usb-service.qti \
    android.hardware.usb.gadget-service.qti \
    audio.usb.default \
    usb_compositions.conf

PRODUCT_PACKAGES += \
    init.qcom.usb.sh \
    init.qcom.usb.rc

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.usb.accessory.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.usb.accessory.xml \
    frameworks/native/data/etc/android.hardware.usb.host.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.usb.host.xml

# Vendor configurations
# Retain display boost hints while leaving compositor affinity to task profiles.
PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/perf/perfboostsconfig.xml:$(TARGET_COPY_OUT_VENDOR)/etc/perf/perfboostsconfig.xml

$(call inherit-product, vendor/xiaomi/sheng/sheng-vendor.mk)

# Vendor service manager
PRODUCT_PACKAGES += \
    vndservicemanager

# sheng has no built-in vibration motor. Keep input-device exclusions, but
# do not advertise a vibrator HAL to the framework.
PRODUCT_COPY_FILES += \
    vendor/qcom/opensource/vibrator/excluded-input-devices.xml:$(TARGET_COPY_OUT_VENDOR)/etc/excluded-input-devices.xml

# WiFi
PRODUCT_PACKAGES += \
    android.hardware.wifi-service \
    wpa_cli \
    wpa_supplicant \
    wpa_supplicant.conf \
    hostapd \
    hostapd_cli \
    libwifi-hal-ctrl \
    libwifi-hal-qcom \
    libkeystore-engine-wifi-hidl \
    libkeystore-wifi-hidl \
    libwifi-hal

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/android.hardware.wifi.direct.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.wifi.direct.xml \
    frameworks/native/data/etc/android.hardware.wifi.passpoint.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.wifi.passpoint.xml \
    frameworks/native/data/etc/android.hardware.wifi.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.wifi.xml \
    frameworks/native/data/etc/android.hardware.wifi.aware.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.hardware.wifi.aware.xml \
    frameworks/native/data/etc/android.software.ipsec_tunnels.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/android.software.ipsec_tunnels.xml

# WiFi firmware symlinks
PRODUCT_PACKAGES += \
    sheng_firmware_wlanmdsp.otaupdate_symlink \
    sheng_firmware_wlan_mac.bin_symlink \
    sheng_firmware_WCNSS_qcom_cfg.ini_symlink

# sheng board configuration
LOCAL_PATH := device/xiaomi/sheng

PRODUCT_CHARACTERISTICS := tablet
PRODUCT_SOONG_NAMESPACES += $(LOCAL_PATH)
PRODUCT_VENDOR_PROPERTIES += \
    ro.sf.lcd_density=400

PRODUCT_PACKAGES += \
    init.sheng.rc \
    charger_fw_fstab.qti fstab.sheng fstab.sheng.vendor_ramdisk

PRODUCT_AAPT_CONFIG := normal
PRODUCT_AAPT_PREF_CONFIG := xxhdpi

PRODUCT_COPY_FILES += \
    frameworks/native/data/etc/tablet_core_hardware.xml:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/tablet_core_hardware.xml \
    $(LOCAL_PATH)/configs/idc/uinput-fpc.idc:$(TARGET_COPY_OUT_VENDOR)/usr/idc/uinput-fpc.idc \
    $(LOCAL_PATH)/configs/keylayout/uinput-fpc.kl:$(TARGET_COPY_OUT_VENDOR)/usr/keylayout/uinput-fpc.kl

# Firmware must also be reachable before ODM is mounted and inside recovery.
SHENG_TOUCH_FIRMWARE := \
    novatek_nt36532_n81a_fw_csot.bin \
    novatek_nt36532_n81a_mp_csot.bin \
    n81a_nova_thp_config.ini
PRODUCT_COPY_FILES += \
    $(foreach f,$(SHENG_TOUCH_FIRMWARE),vendor/xiaomi/sheng/proprietary/odm/firmware/$(f):$(TARGET_COPY_OUT_RECOVERY)/root/vendor/firmware/$(f)) \
    $(foreach f,$(SHENG_TOUCH_FIRMWARE),vendor/xiaomi/sheng/proprietary/odm/firmware/$(f):$(TARGET_COPY_OUT_VENDOR_RAMDISK)/lib/firmware/$(f))

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/audio/mixer_paths_kalama_mtp.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/mixer_paths_kalama_mtp.xml \
    $(LOCAL_PATH)/configs/audio/resourcemanager_kalama_mtp.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio/sku_kalama/resourcemanager_kalama_mtp.xml \
    vendor/xiaomi/sheng/proprietary/odm/etc/acdbdata/Forte/Forte_acdb_cal.acdb:$(TARGET_COPY_OUT_ODM)/etc/acdbdata/kalama_mtp/Forte_acdb_cal.acdb \
    vendor/xiaomi/sheng/proprietary/odm/etc/acdbdata/Forte/Forte_workspaceFileXml.qwsp:$(TARGET_COPY_OUT_ODM)/etc/acdbdata/kalama_mtp/Forte_workspaceFileXml.qwsp \
    vendor/xiaomi/sheng/proprietary/odm/etc/acdbdata/Forte/Forte_acdb_cal.acdb:$(TARGET_COPY_OUT_VENDOR)/etc/acdbdata/kalama_mtp/Forte_acdb_cal.acdb \
    vendor/xiaomi/sheng/proprietary/odm/etc/acdbdata/Forte/Forte_workspaceFileXml.qwsp:$(TARGET_COPY_OUT_VENDOR)/etc/acdbdata/kalama_mtp/Forte_workspaceFileXml.qwsp

# Device-specific HALs, input, audio and overlays are populated from the
# read-only stock extraction during bring-up; see docs/BRINGUP.md.

# Preserve real child mounts when debug overlayfs is recreated by init.
$(call inherit-product, $(LOCAL_PATH)/interfaces/compat/overlay-remounter/product.mk)
$(call inherit-product, $(LOCAL_PATH)/interfaces/compat/first-stage-init/product.mk)

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/idc/NVTCapacitivePenM80p.idc:$(TARGET_COPY_OUT_VENDOR)/usr/idc/NVTCapacitivePenM80p.idc \
    $(LOCAL_PATH)/configs/idc/NVTCapacitivePenP81c.idc:$(TARGET_COPY_OUT_VENDOR)/usr/idc/NVTCapacitivePenP81c.idc \
    $(LOCAL_PATH)/configs/idc/NVTCapacitiveTouchScreen.idc:$(TARGET_COPY_OUT_VENDOR)/usr/idc/NVTCapacitiveTouchScreen.idc \
    $(LOCAL_PATH)/rootdir/etc/vendor.qti.camera.provider-service_64.rc:$(TARGET_COPY_OUT_ODM)/etc/init/vendor.qti.camera.provider-service_64.rc

PRODUCT_PACKAGES += sheng-touch-report

PRODUCT_COPY_FILES += \
    $(LOCAL_PATH)/configs/audio/sku_kalama/audio_effects.xml:$(TARGET_COPY_OUT_VENDOR)/etc/audio_effects.xml

# Xiaomi apps can require the vendor tablet class as well as Android tablet
# configuration. Keep this compatibility surface and classpath adapter local.
PRODUCT_PACKAGES += \
    sheng-tablet-compat \
    sheng-tablet-compat-init \
    sheng-derive-classpath

# Populate missing per-user min/peak refresh settings without replacing choices.
PRODUCT_PACKAGES += ShengDisplayDefaults

# Manual USB power-role tile; platform signature grants MANAGE_USB.
PRODUCT_PACKAGES += ShengUsbPower

# Synchronize Android's double-tap switch through the stock sheng THP V2 ABI.
PRODUCT_PACKAGES += ShengTouch sheng-touchctl

# Permanent pogo endpoints need the actual attachment and cover-fold policy.
PRODUCT_PACKAGES += ShengKeyboardPresence

# Independent Settings entry for verified Focus Pen identity and information.
PRODUCT_PACKAGES += ShengPenSettings

# Persistent pen transport with the frozen vendor control interface.
PRODUCT_PACKAGES += ShengStylus vendor.lineage.sheng.stylus-service

PRODUCT_COPY_FILES += \
    $(foreach product,4d80 3280 5081 3281,$(LOCAL_PATH)/configs/keylayout/sheng-pen-companion.kl:$(TARGET_COPY_OUT_VENDOR)/usr/keylayout/Vendor_0022_Product_$(product).kl) \
    $(foreach product,4d80 3280 5081 3281,$(LOCAL_PATH)/configs/keylayout/sheng-pen-companion.kl:$(TARGET_COPY_OUT_VENDOR)/etc/permissions/Vendor_0022_Product_$(product).kl)

# Keep the QTI RGB service with its default-OFF output gate; no Settings control.
PRODUCT_PACKAGES += vendor.qti.hardware.lights-service.sheng

# Histen speaker insert, in-process music renderer, and stock service fallback.
PRODUCT_PACKAGES += \
    libsheng_histen_speaker_effect \
    libsheng_histen_headphone_effect \
    sheng-histen-hpd \
    libsheng_histen_direct \
    sheng-histend \
    sheng-histen-runtime

# ShengDolby selects the ViPER insert for the active media output.
PRODUCT_PACKAGES += libsheng_viper_re
$(call inherit-product, device/xiaomi/sheng/interfaces/compat/viper/cure-product.mk)
