#!/system/bin/sh
# SPDX-License-Identifier: Apache-2.0
PATH=/system/bin:/system/xbin; export PATH
cd /data/adb/modules/sheng_m80p_trial || exit 1
if [ "$(readlink /proc/self/ns/mnt)" != "$(readlink /proc/1/ns/mnt)" ]; then
    [ "$1" != entered ] || exit 1
    exec nsenter -t 1 -m /system/bin/sh "$PWD/action.sh" entered
fi
[ ! -e disable ] && [ ! -e remove ] && sha256sum -c SHA256SUMS >/dev/null || { echo 'FAILED 模块已禁用或文件校验失败'; exit 1; }
boot=$(cat /proc/sys/kernel/random/boot_id) && [ -n "$boot" ] || { echo 'FAILED 读取启动标识'; exit 1; }
if [ -f active ] && [ "$(cat active)" = "$boot" ]; then
    touch stop || exit 1
    echo '正在请求停止。'
    for i in $(seq 1 30); do
        sleep 0.5
        result=$(cat status 2>/dev/null)
        case "$result" in
            'RESTORED 175') echo "$result"; exit 0;;
            FAILED*|REBOOT*) echo "$result"; exit 1;;
        esac
    done
    echo 'REBOOT 未确认恢复，请重启'; exit 1
fi
echo 'V4 请抬笔，触控服务会短暂重启。'
exec /system/bin/sh "$PWD/trial.sh" "$boot" 2>&1
