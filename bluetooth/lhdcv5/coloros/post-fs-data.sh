#!/system/bin/sh
set -eu
cd "${0%/*}"
[ "$(getprop ro.product.vendor.device)" = sheng ] || exit 0
lib=/system/lib64/vendor.oplus.hardware.a2dp_offload-V1-ndk.so
[ -f "$lib" ] || exit 0
case "$(sha256sum "$lib")" in
  3c386ac2d3e2f03dc2895d10c11c046b324cae6c7f30d10c92feb082334f2e7e*) ;;
  *) exit 0 ;;
esac
grep -q AUDIO_FORMAT_LHDC /vendor/etc/audio/sku_kalama/audio_policy_configuration.xml || exit 0
chcon u:object_r:system_lib_file:s0 bridge.so
mount -o bind "$PWD/bridge.so" "$lib"
