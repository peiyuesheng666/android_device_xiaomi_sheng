PATH=/system/bin:/system/xbin; export PATH
[ "$(id -u)" = 0 ] && [ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ] || { echo '需要 Root 和系统挂载空间'; exit 1; }
boot=$(cat /proc/sys/kernel/random/boot_id) && [ -n "$boot" ] || exit 1
work=/data/adb/sheng-m80p-temp-$boot
if [ "$1" = stop ]; then
    [ -f "$work/active" ] && touch "$work/stop" && echo '已请求停止，请等待恢复确认。' || echo '未找到运行中的试验。'
    exit 0
fi
[ ! -e /data/adb/modules/sheng_m80p_trial ] || { echo '请先卸载旧试验模块并重启'; exit 1; }
[ "$(getprop sys.boot_completed)" = 1 ] && [ "$(getprop ro.sys.safemode)" != 1 ] && [ "$(getprop persist.sys.safemode)" != 1 ] || { echo '系统未正常启动，禁止试验'; exit 1; }
[ ! -e "$work" ] || { echo '已有试验或状态未知，请先重启'; exit 1; }
compatible && ordinary && live "$(getpid)" || { echo "检查失败：笔型=$(cat "$mask")，服务=$(getprop init.svc.$svc)"; exit 1; }
case "$1" in check) echo '原配置 175，普通笔已连接，服务正常'; echo 'CHECK OK'; exit 0;; start) ;; *) exit 1;; esac
umask 077
mkdir "$work" && cd "$work" || exit 1
