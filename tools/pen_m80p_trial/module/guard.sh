# SPDX-License-Identifier: Apache-2.0
ini=/odm/firmware/n81a_nova_thp_config.ini
exe=/vendor/bin/sheng-touch-report
mask=/sys/module/nt36532_touch/parameters/sheng_pen_model_mask
hold=/sys/module/nt36532_touch/parameters/sheng_m80p_contact_hold_ms
svc=vendor.sheng-touch-report
base=69e294d3358c5f08dd804219455f6259ecdc590263f28373d568a2b46d481554
testhash=94df69dc6568cc1b0b8eb00ab991603cd4ef7d4bb0ac23fab3f8a6f78baa2505
m80_digest(){ sha256sum "$1" | awk '{print $1}'; }
m80_expect(){
    [ "$2" = "$3" ] && return 0
    echo "FAILED $1 实际值=[$2] 预期=[$3]" >&2
    return 1
}
compatible(){
    m80_expect 设备 "$(getprop ro.product.product.device)" sheng &&
    m80_expect 产品 "$(getprop ro.product.product.name)" custom_sheng &&
    m80_expect 内核 "$(uname -r)" 6.18.39-peiyuesheng-sheng-kernel &&
    m80_expect 触控程序 "$(m80_digest "$exe")" 22a3662e8e9f834a3c96895d795d0cfbb64f18087a14930fd2de0c17b888ffe4 &&
    m80_expect THP配置 "$(m80_digest "$ini")" "$base" &&
    { [ -r "$mask" ] && [ -r "$hold" ] || { echo "FAILED 无法读取笔型或保持时间" >&2; return 1; }; }
}
ordinary(){ [ "$(cat "$mask")" = 8 ]; }
