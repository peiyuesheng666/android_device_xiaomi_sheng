#!/system/bin/sh
# SPDX-License-Identifier: Apache-2.0
cd "${0%/*}" || exit 1
exec >mount.log 2>&1
[ ! -e disable ] && [ ! -e remove ] || exit 1
sha256sum -c payload.sha256 && sha256sum -c stock.sha256 || exit 1
mounted=''
undo_cast(){
    for dest in $mounted; do
        [ "$(stat -Lc '%d:%i' "$dest")" = "$(stat -Lc '%d:%i' "payload$dest")" ] && umount "$dest"
    done
}
trap undo_cast EXIT
while read -r digest dest; do
    ctx=$(ls -Zd "$dest" | awk '{print $1}')
    case "$ctx" in u:object_r:*:s0) ;; *) exit 1;; esac
    chcon "$ctx" "payload$dest" || exit 1
    mount -o bind "$PWD/payload$dest" "$dest" || exit 1
    mounted="$dest $mounted"
done < stock.sha256
sha256sum -c live.sha256 || exit 1
trap - EXIT
echo 'MOUNT OK'
