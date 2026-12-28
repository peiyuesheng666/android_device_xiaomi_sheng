#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# build.sh NEW_ABSOLUTE_OUT [full|modules|preflight|graph]
set -euo pipefail
d=$(dirname "$(realpath "$0")"); root=$(realpath "$d/../../../../../..")
if [[ $# -lt 1 || $# -gt 2 || $1 != /* ]]; then echo 'Usage: build.sh NEW_ABSOLUTE_OUT [full|modules|preflight|graph]' >&2; exit 2; fi
mode=${2:-modules}
case $mode in full|modules|preflight|graph) ;; *) exit 2;; esac
if [[ $(readlink /proc/self/ns/mnt) == "$(readlink /proc/1/ns/mnt)" ]]; then
  exec unshare -m --propagation private -- "$0" "$@"
fi
export OUT_DIR
OUT_DIR=$(realpath -m "$1")
if [[ $mode == full || $mode == graph ]]; then
    storage_args=(--full --memory)
    if [[ -n ${SHENG_EXTERNAL_OUT_RECEIPT:-} ]]; then
        storage_args+=(--external-out-receipt "$SHENG_EXTERNAL_OUT_RECEIPT")
    fi
    python3 -B "$root/device/xiaomi/sheng/tools/check_sheng_build_storage.py" "${storage_args[@]}" -- \
        "$root" "$OUT_DIR" "$OUT_DIR/sheng-build" "${TMPDIR:-/tmp}" "$root/device/xiaomi/sheng/tools"
fi
if [[ ${SHENG_BUILD_RESUME:-0} == 1 ]]; then
    # Resume only the same isolated product output; never adopt another build.
    python3 -B - "$OUT_DIR" "$root" <<'RESUME'
import json, sys
from pathlib import Path
out, root = map(Path, sys.argv[1:])
identity = json.loads((out / 'sheng-full-build-origin.json').read_text())
if identity != {'out': str(out), 'root': str(root), 'product': 'custom_sheng-cp2a-userdebug'}:
    raise SystemExit('Refusing unrelated resume output')
if not (out / 'full-source-staging.json').is_file():
    raise SystemExit('Missing original isolated full-build staging receipt')
RESUME
else
    mkdir "$OUT_DIR" # A fresh output, separate from every reference build.
    python3 -B - "$OUT_DIR" "$root" <<'ORIGIN'
import json, sys
from pathlib import Path
out, root = map(Path, sys.argv[1:])
(out / 'sheng-full-build-origin.json').write_text(json.dumps(
    {'out': str(out), 'root': str(root), 'product': 'custom_sheng-cp2a-userdebug'}))
ORIGIN
fi
work=$(mktemp -d "${TMPDIR:-/tmp}/sheng-bt-src.XXXXXXXX")
bt=$root/packages/modules/Bluetooth
expected=af925d08ea46426e27b1dc6f8d15e7a7f1b2f7ae
[[ $(git -C "$bt" rev-parse HEAD) == "$expected" ]]
# Reverse-order cleanup also releases framework bindings on build failure.
mounts=()
cleanup() {
    local status=$? failed=0 i
    trap - EXIT
    for ((i=${#mounts[@]}-1; i>=0; i--)); do
        umount "${mounts[i]}" || failed=1
    done
    if ((failed == 0)); then
        rm -rf -- "$work"
    else
        echo "Retained private staging after cleanup failure: $work" >&2
        ((status != 0)) || status=1
    fi
    exit "$status"
}
trap cleanup EXIT
# POSIX multiprocessing locks must not share another project's full /dev/shm.
# The namespace is private: this bounded tmpfs vanishes with the build and
# never deletes, resizes, or hides files from the host namespace.
mount -t tmpfs -o size=256m,mode=1777,nosuid,nodev sheng-build-shm /dev/shm
mounts+=(/dev/shm)
private_overlay() {
    local target=$1 index=${#mounts[@]}
    mkdir "$work/upper-$index" "$work/mount-work-$index"
    mount -t overlay overlay -o "lowerdir=$target,upperdir=$work/upper-$index,workdir=$work/mount-work-$index" "$target"
    mounts+=("$target")
}
private_bind() {
    mount --bind "$1" "$2"
    mounts+=("$2")
    mount -o remount,bind,ro "$2"
}
# Scope the host runtime tuning to this private build, never the public checkout.
private_overlay "$root/build/soong"
(cd "$root/build/soong" &&
    git apply --check "$root/device/xiaomi/sheng/tools/patches/sheng-soong-memory.patch" &&
    git apply "$root/device/xiaomi/sheng/tools/patches/sheng-soong-memory.patch")
private_overlay "$bt"
vendor=$root/vendor/xiaomi/sheng
private_overlay "$vendor"
# Reapply the complete extraction hook in the private vendor view. Selecting
# only its ARM32 step drops existing Dolby, Codec2 and GraphicBuffer fixes
# when this checkout still contains older generated declarations.
python3 -B - "$root/device/xiaomi/sheng/tools" "$vendor/Android.bp" <<'PY'
from pathlib import Path
import sys
sys.path.insert(0, sys.argv[1])
from postprocess_vendor import postprocess_vendor
postprocess_vendor(Path(sys.argv[2]).parent)
PY
python3 -B "$d/prepare_vendor_abi.py" "$vendor" --readelf "$(command -v readelf)"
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
if [[ $mode != modules ]]; then
    for repository in bionic vendor/lineage frameworks/base packages/apps/Settings; do
        private_overlay "$root/$repository"
    done
    python3 -B "$root/device/xiaomi/sheng/tools/stage_full_public_fixes.py" \
        --rom "$root" --output "$OUT_DIR/full-source-staging.json"
    # Stage the sheng-only input change in this private mount namespace.
    pointer=$root/frameworks/native/services/inputflinger/PointerChoreographer.cpp
    patch --batch --forward -F0 -o "$work/PointerChoreographer.cpp" "$pointer" \
        < "$root/device/xiaomi/sheng/interfaces/input/keyboard/PointerChoreographer.cpp.patch"
    private_bind "$work/PointerChoreographer.cpp" "$pointer"
    server=$root/frameworks/base/services/core/java/com/android/server
    for file in power/AttentionDetector.java attention/AttentionManagerService.java; do
        patch --batch --forward -F0 -o "$work/${file##*/}" "$server/$file" \
            < "$root/device/xiaomi/sheng/interfaces/input/attention/${file##*/}.patch"
        private_bind "$work/${file##*/}" "$server/$file"
    done
    # An overlay directory lets Soong see the added HDR Java source without
    # adding anything to the platform checkout.
    view=$root/frameworks/base/core/java/android/view
    hdr=$root/device/xiaomi/sheng/interfaces/display/hdr/v6
    echo "370faf87adf88102928352381a970d215f50e46fb6326d0f7a009cb2ff956c6e  $view/HdrRenderState.java" | sha256sum -c -
    echo "4a9e48f073d24b948e0500a0756d4af0aa4b8e5995052aead7176876d51751ac  $view/ViewRootImpl.java" | sha256sum -c -
    private_overlay "$view"
    for file in HdrRenderState.java ViewRootImpl.java; do
        patch --batch --forward -F0 -o "$work/$file" "$view/$file" < "$hdr/$file.patch"
        cp "$work/$file" "$view/$file"
    done
    [[ ! -e $view/ShengHdrRelease.java ]]
    cp "$hdr/ShengHdrRelease.java" "$view/"
    mount -o remount,ro "$view"
    # Stage the sheng-only fingerprint AIDL session/callback fix in a private
    # overlay so the public hardware/xiaomi checkout remains read-only.
    fp=$root/hardware/xiaomi/aidl/fingerprint
    fppatch=$root/device/xiaomi/sheng/interfaces/biometrics/fingerprint
    echo "3ee7fb6a20030d51ae38dfdd4b3bb85ddbd5d2a1bea77dee06a590b602942a8a  $fp/Fingerprint.cpp" | sha256sum -c -
    echo "54c3b267ac6eb92b26ab053d2a1b42c1769f2f5cdd4181e82488f75732646068  $fp/Fingerprint.h" | sha256sum -c -
    echo "e4edb75d7b5e606773b5e7d7e5eb5c90c564264312a173103b963294f839facb  $fp/Session.cpp" | sha256sum -c -
    echo "bfcbd664f81706e0178c631d1cfe1dc9aec73addb851d30676d64f08b65d7369  $fp/Session.h" | sha256sum -c -
    private_overlay "$fp"
    for file in EnumerationState.h Fingerprint.cpp Fingerprint.h Session.cpp Session.h; do
        cp "$fppatch/$file" "$fp/$file"
    done
    mount -o remount,ro "$fp"
fi
if [[ $mode == preflight ]]; then
    echo "Private source staging passed; no Android compilation was run. Receipts: $OUT_DIR"
    exit 0
fi
# This Pixel branch resolves Starlark @config relative to the ROM root.
# Retain the caller-selected isolated output, but pass its relative spelling.
OUT_DIR=$(realpath --relative-to="$root" "$OUT_DIR")
set +u
source build/envsetup.sh
lunch custom_sheng-cp2a-userdebug
set -u
jobs=${SHENG_BUILD_JOBS:-4}
[[ $jobs =~ ^[1-9][0-9]*$ && $jobs -le 24 ]] || { echo 'Invalid SHENG_BUILD_JOBS' >&2; exit 2; }
if [[ $mode == graph ]]; then
    # Resolve the actual complete product graph, without building flashable images.
    m -j"$jobs" nothing
elif [[ $mode == full ]]; then
    m -j"$jobs" pixelos idmap2-host aapt2 secilc
    python3 "$root/device/xiaomi/sheng/tools/verify_sheng_policy.py" \
        "$OUT_DIR/target/product/sheng" "$OUT_DIR/host/linux-x86/bin/secilc"
    python3 "$d/audit_product.py" "$OUT_DIR/target/product/sheng" \
        --readelf "$(command -v readelf)" > "$OUT_DIR/lhdc-vendor-abi.json"
    python3 "$root/device/xiaomi/sheng/tools/verify_sheng_network_artifacts.py" \
        --product "$OUT_DIR/target/product/sheng" --host-bin "$OUT_DIR/host/linux-x86/bin" \
        > "$OUT_DIR/network-artifacts.json"
    python3 "$root/device/xiaomi/sheng/tools/verify_sheng_desktop_apk.py" \
        "$OUT_DIR/target/product/sheng/system_ext/priv-app/Settings/Settings.apk" \
        --overlay "$OUT_DIR/target/product/sheng/odm/overlay/SettingsResOverlaySheng.apk" \
        --aapt2 "$OUT_DIR/host/linux-x86/bin/aapt2" > "$OUT_DIR/desktop-settings-apk.json"
    python3 "$root/device/xiaomi/sheng/tools/verify_sheng_network_artifacts.py" \
        --target-files-dir "$OUT_DIR/target/product/sheng/obj/PACKAGING/target_files_intermediates/custom_sheng-target_files" \
        --host-bin "$OUT_DIR/host/linux-x86/bin" > "$OUT_DIR/network-target-files.json"
else
    m -j"$jobs" com.android.bt ShengDolby vendorimage
fi
