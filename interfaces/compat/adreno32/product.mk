# SPDX-License-Identifier: Apache-2.0
# Hardware ARM32 Adreno support. Do not include in a 64-bit-only product.
PRODUCT_PACKAGES += \
    sheng_adreno32_libEGL_adreno \
    sheng_adreno32_libGLESv2_adreno \
    sheng_adreno32_libGLESv1_CM_adreno \
    sheng_adreno32_eglSubDriverAndroid \
    sheng_adreno32_libq3dtools_esx \
    sheng_adreno32_libq3dtools_adreno \
    sheng_adreno32_libVkLayer_ADRENO_qprofiler \
    sheng_adreno32_vulkan_adreno \
    sheng_adreno32_libadreno_utils \
    sheng_adreno32_libgsl \
    sheng_adreno32_libllvm_glnext \
    sheng_adreno32_libCB \
    sheng_adreno32_libOpenCL \
    sheng_adreno32_libadreno_app_profiles \
    sheng_adreno32_libkernelmanager \
    sheng_adreno32_libllvm_qgl \
    sheng_adreno32_libkcl \
    sheng_adreno32_libllvm_qcom \
    sheng_adreno32_vendor_qti_qspmhal_1_0 \
    sheng_adreno32_libEGL_adreno_alias \
    sheng_adreno32_libGLESv2_adreno_alias \
    sheng_adreno32_libq3dtools_adreno_alias \
    android.hardware.graphics.mapper@4.0-impl-qti-display-sheng:32

# ARM32 stock audio HAL closure; each module has ELF checks enabled.
PRODUCT_PACKAGES += \
    sheng_lx_osal32 \
    sheng_ar_acdb32 \
    sheng_ar_gpr32 \
    sheng_ar_gsl32 \
    sheng_lx_ar_util32 \
    sheng_ats32 \
    sheng_agm32 \
    sheng_audio_primary_kalama32 \
    sheng_ar_pal32 \
    sheng_audiocloudctrl32 \
    sheng_gyro_fusion_interface32 \
    sheng_mispowerop32 \
    sheng_misfpsop32 \
    sheng_pal_hidl_impl32 \
    sheng_agm_hidl_impl32 \
    sheng_agmclient32 \
    sheng_resampler32 \
    sheng_minksocket_vendor32 \
    sheng_qrtr32
