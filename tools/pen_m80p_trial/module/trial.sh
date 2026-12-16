#!/system/bin/sh
# SPDX-License-Identifier: Apache-2.0
cd /data/adb/modules/sheng_m80p_trial || exit 1
. ./guard.sh
umask 077
lock="trial.$1.lock"
mkdir "$lock" || { echo 'FAILED 试验锁被占用，若无正在运行的试验请重启'; exit 1; }
state(){ echo "$*"; echo "$*" > status.tmp && mv -f status.tmp status; }
phase(){ stage=$1; state "V4 $stage" || exit 1; }
getpid(){
    [ "$(getprop "init.svc.$svc")" = running ] || return 1
    for candidate in $(getprop "init.svc_debug_pid.$svc") $(pidof sheng-touch-report); do
        if live "$candidate"; then echo "$candidate"; return 0; fi
    done
    for path in /proc/[0-9]*/exe; do
        [ "$(readlink "$path" 2>/dev/null)" = "$exe" ] || continue
        candidate=${path#/proc/}; echo "${candidate%/exe}"; return 0
    done
    return 1
}
live(){
    case "$1" in ''|*[!0-9]*) return 1;; esac
    [ "$(getprop "init.svc.$svc")" = running ] && [ "$(readlink /proc/"$1"/exe)" = "$exe" ]
}
restart(){
    before=$(getpid)
    setprop ctl.restart "$svc" || return 1
    for step in $(seq 1 40); do
        sleep 0.2
        pid=$(getpid)
        if [ "$pid" != "$before" ] && live "$pid"; then return 0; fi
    done
    return 1
}
label(){ ls -Zd "$1" | awk '{print $1}'; }
identity(){ stat -Lc '%d:%i' "$1"; }
watch=; mine=; mounted=0; changed=0; ok=0
unwatch(){ if [ -n "$watch" ]; then kill -9 "$watch" 2>/dev/null; wait "$watch" 2>/dev/null; watch=; fi; }
cleanup(){
    trap - EXIT; trap '' TERM INT HUP PIPE
    if [ "$lost_output" = 1 ]; then exec >/dev/null 2>&1; fi
    echo "V4 正在清理，上一阶段 $stage"
    unwatch
    if [ "$mounted" = 1 ] || { [ -n "$mine" ] && [ "$(identity "$ini")" = "$mine" ]; }; then
        if [ "$(identity "$ini")" != "$mine" ] || ! umount "$ini" || [ "$(m80_digest "$ini")" != "$base" ]; then
            state 'REBOOT 无法核实挂载，立即重启恢复'; rm -f active stop; return
        fi
    fi
    if [ "$changed" = 1 ]; then
        if ! restart || [ "$(m80_digest "/proc/$pid/root$ini")" != "$base" ]; then
            state 'REBOOT 请重启恢复触控服务'; rm -f active stop; return
        fi
    fi
    rm -f active stop candidate.ini
    if [ "$ok" = 1 ]; then state 'RESTORED 175'; else state "FAILED $stage，未启用或已撤回，请截图"; fi
    rmdir "$lock"
}
trap cleanup EXIT; trap 'lost_output=1; exit 1' PIPE; trap 'exit 1' TERM INT HUP
phase 检查启动状态
[ "$(getprop sys.boot_completed)" = 1 ] && [ "$(getprop ro.sys.safemode)" != 1 ] && [ "$(getprop persist.sys.safemode)" != 1 ] || exit 1
phase 检查R2原配置
compatible || exit 1
phase 检查普通笔型号
ordinary || { echo "mask=$(cat "$mask") 仅连接普通笔并取下"; exit 1; }
phase 检查触控服务
live "$(getpid)" || exit 1
[ ! -e disable ] && [ ! -e remove ] || exit 1
rm -f stop
cat /proc/sys/kernel/random/boot_id >active || exit 1
echo "mask=$(cat "$mask") hold=$(cat "$hold") baseline=$base"
phase 生成155配置
sed 's/^    stylus_up_threshold=175$/    stylus_up_threshold=155/' "$ini" >candidate.ini || exit 1
[ "$(m80_digest candidate.ini)" = "$testhash" ] || exit 1
phase 读取原配置标签
ctx=$(label "$ini"); case "$ctx" in u:object_r:*:s0) ;; *) exit 1;; esac
phase 设置临时文件标签
chmod 0644 candidate.ini && chcon "$ctx" candidate.ini && [ "$(label candidate.ini)" = "$ctx" ] || exit 1
mine=$(identity candidate.ini); [ -n "$mine" ] && ordinary || exit 1
phase 挂载临时配置
mount -o bind "$PWD/candidate.ini" "$ini" || exit 1
mounted=1
[ "$(identity "$ini")" = "$mine" ] || exit 1
phase 启动文件监听
inotifyd - "$ini:ar" > reads.log & watch=$!
sleep 0.3
kill -0 "$watch" && ordinary || exit 1
phase 重启触控服务
changed=1
restart || exit 1
phase 检查打开和读取事件
for n in $(seq 1 25); do grep -q '^a' reads.log && grep -q '^r' reads.log && break; sleep 0.2; done
unwatch
grep -q '^a' reads.log && grep -q '^r' reads.log || exit 1
phase 核对进程配置与笔型
[ "$(m80_digest "/proc/$pid/root$ini")" = "$testhash" ] && live "$pid" && ordinary || exit 1
[ ! -f stop ] || exit 1
state "ACTIVE 155 / M80p / PID $pid" || exit 1
ok=1
echo '现在切到采集应用，保留管理器后台。约3分钟后自动恢复。' 
for tick in $(seq 1 180); do
    [ ! -f stop ] && [ ! -e disable ] && [ ! -e remove ] && ordinary && [ -d "/proc/$pid" ] || break
    sleep 1
done
exit 0
