#!/bin/bash
set -e
r=${SHENG_REPORTS:?}/sheng-build-20261209
root=/root/sheng-pixelos/android
cd "$root"
out=$(tr -d '\r\n' < "$r/out-relative.txt")
export OUT_DIR="$out" SOONG_NINJA=ninja NINJA_HIGHMEM_NUM_JOBS=2
export GOMEMLIMIT=16GiB GOGC=50
camera_report="${SHENG_REPORTS:?}/camera-joint-build-20261212"
export SHENG_BUILD_REPORT="$camera_report"
test "$out" = out-sheng-abi32-sched-n34vm25g
test "$(sha256sum vendor/lineage/build/soong/Android.bp | cut -d' ' -f1)" = 4321b081fe6c9d1d6883e56646170c64698c876acda2c6708a7fbbcc271bbb42
test "$(sha256sum vendor/xiaomi/sheng/Android.bp | cut -d' ' -f1)" = a84b4f33957dd09448dad026fbc88fae1528ceacc4a3bb3654dedc63742d4a35
mount --make-rprivate /

# Session-only private source views; underlying repositories remain unchanged.
d=$root/device/xiaomi/sheng/bluetooth/lhdcv5
session=${SHENG_REPORTS:?}/lhdc-192-20261211
work=$(cat "$session/session-source-view.txt")
[[ "$work" == /tmp/sheng-lhdc-build.* && -d "$work/bt/upper" && -d "$work/vendor/upper" ]]
python3 - "$session" <<'CHECK'
from pathlib import Path
import json,sys,hashlib
r=Path(sys.argv[1]); result=json.loads((r/'module-build-session.json').read_text())
assert result.get('exit_code') == 0, 'Modules must complete successfully before full build'
receipt=json.loads((r/'module-input-receipt.json').read_text())
d=Path('/root/sheng-pixelos/android/device/xiaomi/sheng')
for name,expected in receipt['input_sha256'].items():
 assert hashlib.sha256((d/name).read_bytes()).hexdigest()==expected,name
CHECK
bt=$root/packages/modules/Bluetooth
v=$root/vendor/xiaomi/sheng
[[ $(git -C "$bt" rev-parse HEAD) == af925d08ea46426e27b1dc6f8d15e7a7f1b2f7ae ]]
[[ -z $(git -C "$bt" status --porcelain -uno) ]]

mount -t overlay overlay -o "lowerdir=$bt,upperdir=$work/bt/upper,workdir=$work/bt/work" "$bt"
mount -t overlay overlay -o "lowerdir=$v,upperdir=$work/vendor/upper,workdir=$work/vendor/work" "$v"
# Reuse exactly the completed module source view, including generated AIDL.
test -f "$bt/system/audio_hal_interface/sheng/include/aidl/vendor/qti/hardware/bluetooth/audio/classicVendorCapabilities.h"
test -f "$v/proprietary/vendor/lib64/libsheng_qti_btaudio_v1.so"
python3 "$d/audit_product.py" "$session/pixel-private-abi-candidate" --readelf "$root/prebuilts/clang/host/linux-x86/clang-r596125/bin/llvm-readelf" > "$camera_report/session-abi-check.json"
printf '%s\n' "$work" > "$camera_report/session-source-view.txt"

for mapping in kernel-header-view/build/soong/Android.bp:vendor/lineage/build/soong/Android.bp "../lhdc-192-20261211/vendor-lhdc-session.bp:vendor/xiaomi/sheng/Android.bp"; do
    view=${mapping%%:*}
    target=${mapping#*:}
    mount --bind "$r/$view" "$root/$target"
    mount -o remount,bind,ro "$root/$target"
done
for target in device/oppo/PBAM00 vendor/oppo/PBAM00; do
    if [ -d "$target" ]; then mount -t tmpfs -o ro,size=4k tmpfs "$target"; fi
done
cg=/sys/fs/cgroup/sheng-abi32-sched-n34vm25g
echo +memory > /sys/fs/cgroup/cgroup.subtree_control
mkdir -p "$cg"
test -z "$(cat "$cg/cgroup.procs")"
echo 23622320128 > "$cg/memory.max"
echo max > "$cg/memory.swap.max"
echo $$ > "$cg/cgroup.procs"
source build/envsetup.sh
lunch custom_sheng-cp2a-userdebug
builder="$root/$out/host/linux-x86/bin/soong_build"
real_builder="$builder.sheng-abi32-real"
test ! -e "$real_builder"
if [ ! -f "$builder" ]; then
    echo "BOOTSTRAP: generating the new OUT bootstrap graph (intentional dry run)."
    set +e
    SOONG_UI_NINJA_ARGS=-n m -j20 --soong-only --skip-ninja droid otapackage idmap2-host > "$r/bootstrap-dry-run.log" 2>&1
    bootstrap_status=$?
    set -e
    printf '%s\n' "$bootstrap_status" > "$r/bootstrap-dry-run.exit"
    test "$bootstrap_status" = 0
    test -f "$out/soong/bootstrap.ninja"
    echo "BOOTSTRAP: compiling the generated Soong analyzer."
    prebuilts/build-tools/linux-x86/bin/ninja -j20 -f "$out/soong/bootstrap.ninja" "$out/host/linux-x86/bin/soong_build" > "$r/bootstrap-compiler.log" 2>&1
fi
builder_sha=$(sha256sum "$builder" | cut -d' ' -f1)
cpus=$(python3 -c 'import os; print(",".join(map(str, sorted(os.sched_getaffinity(0))[:6])))')
mv -- "$builder" "$real_builder"
printf '#!/bin/sh\nexport GOMEMLIMIT=16GiB GOGC=50\nexec /usr/bin/taskset -c "%s" "%s" "$@"\n' "$cpus" "$real_builder" > "$builder"
chmod 755 "$builder"
touch -r "$real_builder" "$builder"
wrapper_sha=$(sha256sum "$builder" | cut -d' ' -f1)
restore_builder() {
    status=$?
    if [ -f "$real_builder" ] && [ "$(sha256sum "$builder" | cut -d' ' -f1)" = "$wrapper_sha" ] && [ "$(sha256sum "$real_builder" | cut -d' ' -f1)" = "$builder_sha" ]; then
        mv -- "$real_builder" "$builder"
    else
        echo 'Generated analyzer changed externally; preserving backup for review' >&2
        status=1
    fi
    exit "$status"
}
trap restore_builder EXIT
echo "FULL BUILD: m -j20 droid otapackage idmap2-host"
m -j20 droid otapackage idmap2-host
