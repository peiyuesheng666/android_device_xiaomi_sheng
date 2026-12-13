#!/bin/bash
set -euo pipefail
r=$PWD
d=$r/device/xiaomi/sheng/bluetooth/lhdcv5/coloros
out=$(realpath "${OUT_DIR:?Set OUT_DIR to the built sheng output}")
work=$(mktemp -d "$out/coloros-lhdc.XXXXXXXX")
c=$r/prebuilts/clang/host/linux-x86/clang-r596125
p=$out/target/product/sheng
b=$r/frameworks/native/libs/binder/ndk
for dir in "$d/aidl" "$d/../aidl"; do
  "$out/host/linux-x86/bin/aidl" --lang=ndk --structured --stability=vintf -I"$dir" -h "$work/include" -o "$work/src" $(find "$dir" -name '*.aidl')
done
"$c/bin/clang++" --sysroot="$r/bionic" -target aarch64-linux-android35 -nostdlib -nostdinc++ \
  -isystem "$c/include/c++/v1" \
  -isystem "$r/bionic/libc/include" \
  -isystem "$r/bionic/libc/kernel/uapi/asm-arm64" \
  -isystem "$r/bionic/libc/kernel/uapi" \
  -isystem "$r/bionic/libc/kernel/android/uapi" -I"$b/include_ndk" -I"$b/include_cpp" -I"$b/include_platform" -I"$work"/include -std=c++17 -fno-exceptions -fno-rtti -fPIC -shared \
  -Wl,--version-script="$d/exports.map" \
  -Wl,-soname,vendor.oplus.hardware.a2dp_offload-V1-ndk.so -fno-stack-protector -fuse-ld=lld \
  -Wl,--allow-shlib-undefined -L"$p/system/lib64" -L"$out/soong/.intermediates/bionic/apex/com.android.runtime/android_common_hwasan_com.android.runtime/image.apex/lib64/bionic" "$d/bridge.cpp" "$work"/src/vendor/qti/hardware/bluetooth/audio/{classicVendorCapabilities,classicVendorConfiguration,AptxAdaptiveR4_TTP}.cpp -lbinder_ndk -lc++ -lc -ldl -llog -o "$work"/bridge.so
cd "$work"
cp "$d"/{module.prop,post-fs-data.sh} .
zip -q Sheng-ColorOS-LHDC.zip module.prop post-fs-data.sh bridge.so
sha256sum bridge.so Sheng-ColorOS-LHDC.zip
pwd
