#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Usage: test-provider.sh EXISTING_SHENG_OUT STOCK_CAPABILITY_PARCEL
set -euo pipefail
d=$(dirname "$(realpath "$0")")
r=$(realpath "$d/../../../../../..")
o=$(realpath "${1:?sheng reference OUT_DIR missing}")
parcel=$(realpath "${2:?captured OS3 capability parcel missing}")
w=$(mktemp -d "${TMPDIR:-/tmp}/sheng-provider.XXXXXXXX")
trap 'rm -rf -- "$w"' EXIT
ndk=vendor/qti/hardware/bluetooth/audio
c=$r/prebuilts/clang/host/linux-x86/clang-r596125
b=$r/frameworks/native/libs/binder/ndk
p=$o/target/product/sheng
api=$o/soong/.intermediates/hardware/interfaces/bluetooth/audio/aidl/android.hardware.bluetooth.audio-V2-ndk-source/gen/include
runtime=("$o"/soong/.intermediates/bionic/apex/com.android.runtime/*/image.apex/bin/linker64)
rt=$(dirname "$(dirname "${runtime[0]}")")
cd "$w"
for source in "$d/aidl/$ndk/"*.aidl; do
  "$o/host/linux-x86/bin/aidl" --lang=ndk --structured --stability=vintf -I"$d/aidl" -o src -h include "$source"
done
"$c/bin/clang++" --sysroot="$r/bionic" -target aarch64-linux-android35 -nostdlib -nostdinc++ \
  -isystem "$c/include/c++/v1" -isystem "$r/bionic/libc/include" -isystem "$r/bionic/libc/kernel/uapi/asm-arm64" \
  -isystem "$r/bionic/libc/kernel/uapi" -isystem "$r/bionic/libc/kernel/android/uapi" \
  -I"$b/include_ndk" -I"$b/include_cpp" -I"$b/include_platform" -Iinclude -I"$api" \
  -std=c++17 -fno-exceptions -fno-rtti -fPIE -pie -fno-stack-protector -fuse-ld=lld \
  -Wl,--allow-shlib-undefined -L"$p/vendor/lib64" -L"$p/system/lib64" -L"$rt/lib64/bionic" \
  "$d/provider_test.cpp" src/"$ndk"/{classicVendorConfiguration,classicVendorCapabilities,AptxAdaptiveR4_TTP}.cpp \
  -l:android.hardware.bluetooth.audio-V2-ndk.so -lbinder_ndk -lc++ -lc -l:libbluetooth_audio_session_aidl_qti.so -o probe
qemu-aarch64 -E "LD_LIBRARY_PATH=$p/vendor/lib64:$p/system/lib64:$rt/lib64/bionic" "$rt/bin/linker64" "$w/probe" < "$parcel"
