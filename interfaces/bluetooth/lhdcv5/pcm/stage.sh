#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# stage.sh REFERENCE_OUT NEW_DIRECTORY PROVIDER_SO
set -euo pipefail
src=$(dirname "$(realpath "$0")")
r=$(realpath "$src/../../../../../../..")
o=$(realpath "$1")
export OUT_DIR=$(realpath -m "$2")
provider=$(realpath "$3")
mkdir "$OUT_DIR"
cd "$OUT_DIR"
cp "$src/pcm.cpp" .
c=$r/prebuilts/clang/host/linux-x86/clang-r596125
b=$r/frameworks/native/libs/binder/ndk
p=$o/target/product/sheng
api=$o/soong/.intermediates/hardware/interfaces/bluetooth/audio/aidl/android.hardware.bluetooth.audio-V2-ndk-source/gen/include
runtime=("$o"/soong/.intermediates/bionic/apex/com.android.runtime/*/image.apex/bin/linker64)
rt=$(dirname "$(dirname "${runtime[0]}")")
"$c/bin/clang++" --sysroot="$r/bionic" -target aarch64-linux-android35 -nostdlib -nostdinc++ \
  -isystem "$c/include/c++/v1" -isystem "$r/bionic/libc/include" -isystem "$r/bionic/libc/kernel/uapi/asm-arm64" \
  -isystem "$r/bionic/libc/kernel/uapi" -isystem "$r/bionic/libc/kernel/android/uapi" \
  -I"$b/include_ndk" -I"$b/include_cpp" -I"$b/include_platform" -Iinclude -I"$api" \
  -std=c++17 -fno-exceptions -fno-rtti -fPIC -shared -fstack-protector-strong -fuse-ld=lld \
  -Wl,--allow-shlib-undefined -L"$p/vendor/lib64" -L"$p/system/lib64" -L"$rt/lib64/bionic" \
  pcm.cpp -Wl,-soname,libsheng_bt_pcm.so,-z,relro,-z,now,-z,max-page-size=16384,--no-as-needed -l:libbluetooth_audio_session_aidl_qti.so -lc++ -lc -ldl -o libsheng_bt_pcm.so
f=android.hardware.bluetooth.audio-impl-qti.so
cp "$provider" "$f"
python3 "$src/adapt.py" "$f"
