#!/system/bin/sh
# SPDX-License-Identifier: Apache-2.0
cd /data/adb/modules/sheng_dp_audio_r2 || exit 1
exec >mount.log 2>&1
[ ! -e disable ] && [ ! -e remove ] || exit 1
dst=/vendor/etc/audio/sku_kalama/resourcemanager_kalama_mtp.xml
src=$PWD/payload.xml
check() {
    sum=$(sha256sum "$1") || exit 1
    [ "${sum%% *}" = "$2" ] || { echo "Mismatch: $1"; exit 1; }
}
check "$dst" dabb48abf7841ad511881195a334496bbe406451b61636e8ff652a70d12ce83f
check "$src" b976b9fa11b3f69057723cf42272bf9c6ac6da30995efcb287ae63c4d470babc
ctx=$(ls -Zd "$dst" | awk '{print $1}')
case "$ctx" in u:object_r:*:s0) ;; *) exit 1;; esac
chcon "$ctx" "$src" || exit 1
mount -o bind "$src" "$dst" || exit 1
if ! cmp -s "$src" "$dst"; then
    umount "$dst"
    exit 1
fi
echo 'DP XML mounted'
