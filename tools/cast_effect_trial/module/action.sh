#!/system/bin/sh
cd /data/adb/modules/sheng_cast_audio || exit 1
if [ "$(readlink /proc/self/ns/mnt)" != "$(readlink /proc/1/ns/mnt)" ]; then
    [ "$1" != entered ] || exit 1
    exec nsenter -t 1 -m /system/bin/sh "$PWD/action.sh" entered
fi
sha256sum -c live.sha256 || { echo '挂载不完整，请停用并重启'; tail -8 mount.log; exit 1; }
case "$(pm path org.lineageos.sheng.dolby)" in package:/product/priv-app/ShengDolby/ShengDolby.apk|package:/system/product/priv-app/ShengDolby/ShengDolby.apk) ;; *) echo '系统音效应用可能被更新版覆盖'; exit 1;; esac
echo '三个文件校验通过，以下为音频线程和音效信息。'
dumpsys -t 5 media.audio_flinger | grep -Ei 'Output thread|Output devices:|Standby:|Histen|ViPER|OReality|MiSound|Dolby Atmos' | head -50
