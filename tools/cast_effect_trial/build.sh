#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
top=$(realpath ../../..); platform=$top/out-sheng-abi32-sched-n34vm25g
product=$platform/target/product/sheng
export OUT_DIR=$(mktemp -d ~/sheng-pixelos/cast.XXXXXXXX)
echo "$OUT_DIR"
export TMPDIR=$OUT_DIR PYTHONDONTWRITEBYTECODE=1
lib=libsheng_histen_speaker_effect.so
src=$PWD/interfaces/compat/histen/effect
libc=$top/bionic/libc
for profile in speaker headphone; do
lib=libsheng_histen_${profile}_effect.so
if [[ $profile == headphone ]]; then src=$PWD/interfaces/compat/histen/headphones/bridge; fi
"$top/prebuilts/clang/host/linux-x86/clang-r584948b/bin/clang" --target=aarch64-linux-android35 -mno-outline-atomics -nostdlibinc -std=gnu11 -O2 -Wall -Wextra -Werror -fPIC -isystem "$libc/include" -isystem "$libc/kernel/uapi/asm-arm64" -isystem "$libc/kernel/uapi" -isystem "$libc/kernel/android/uapi" -isystem "$top/hardware/libhardware/include_all" -isystem "$top/system/core/libcutils/include" -isystem "$top/system/media/audio/include" -nostdlib -fuse-ld=lld -L"$product/apex/com.android.runtime/lib64/bionic" -Wl,-z,defs,-z,relro,-z,now,-z,max-page-size=16384,--build-id=sha1 -fvisibility=hidden -shared '-Wl,-rpath,$ORIGIN' -Wl,-soname,"$lib" "$src/effect.c" "$src/transport.c" -Wl,--as-needed -ldl -lm -lc -o "$OUT_DIR/$lib"
done
python3 tools/build_sheng_dolby_scoped.py --rom "$top" --platform-out "$platform" --previous-apk "$product/product/priv-app/ShengDolby/ShengDolby.apk" --out "$OUT_DIR/app"
