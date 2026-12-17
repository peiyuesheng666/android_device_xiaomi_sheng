#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# build.sh NEW_ABSOLUTE_OUT [full|modules]
set -euo pipefail
d=$(dirname "$(realpath "$0")"); root=$(realpath "$d/../../../../../..")
if [[ $# -lt 1 || $# -gt 2 || $1 != /* ]]; then echo 'Usage: build.sh NEW_ABSOLUTE_OUT [full|modules]' >&2; exit 2; fi
mode=${2:-modules}
case $mode in full|modules) ;; *) exit 2;; esac
if [[ $(readlink /proc/self/ns/mnt) == "$(readlink /proc/1/ns/mnt)" ]]; then
  exec unshare -m --propagation private -- "$0" "$@"
fi
export OUT_DIR
OUT_DIR=$(realpath -m "$1")
mkdir "$OUT_DIR" # A fresh output, separate from every reference build.
work=$(mktemp -d "${TMPDIR:-/tmp}/sheng-bt-src.XXXXXXXX")
bt=$root/packages/modules/Bluetooth
expected=af925d08ea46426e27b1dc6f8d15e7a7f1b2f7ae
[[ $(git -C "$bt" rev-parse HEAD) == "$expected" ]]
mkdir "$work/upper" "$work/mount-work"
mount -t overlay overlay -o "lowerdir=$bt,upperdir=$work/upper,workdir=$work/mount-work" "$bt"
vendor=$root/vendor/xiaomi/sheng
mkdir "$work/vendor-upper" "$work/vendor-work"
mount -t overlay overlay -o "lowerdir=$vendor,upperdir=$work/vendor-upper,workdir=$work/vendor-work" "$vendor"
trap 'umount "$vendor" && umount "$bt" && rm -rf -- "$work"' EXIT
bash "$d/pcm/prepare-provider.sh" "$vendor"
(cd "$bt" && git apply --check "$d/pixelos-bt.patch" && git apply "$d/pixelos-bt.patch" &&
    git apply --check "$d/qti-controller.patch" && git apply "$d/qti-controller.patch")
h=$bt/system/audio_hal_interface/sheng
mkdir "$h"; cp "$d/"{selection.h,offload.h} "$h/"
for f in "$d"/aidl/vendor/qti/hardware/bluetooth/audio/*.aidl; do
    "$root/prebuilts/build-tools/linux-x86/bin/aidl" --lang=ndk --structured --stability=vintf \
        -I"$d/aidl" -o "$h/src" -h "$h/include" "$f"
done
cd "$root"
set +u
source build/envsetup.sh
lunch custom_sheng-cp2a-userdebug
if [[ $mode == full ]]; then m; else m com.android.bt ShengDolby vendorimage; fi
