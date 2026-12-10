# SPDX-License-Identifier: Apache-2.0
# Keep the primary zygote and dex compiler 64-bit while supporting ARM32 apps.
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit.mk)
PRODUCT_VENDOR_PROPERTIES += dalvik.vm.dex2oat64.enabled=true

# This board uses Codec2; enabling an application ABI does not add an OMX service.
TARGET_SUPPORTS_OMX_SERVICE := false
