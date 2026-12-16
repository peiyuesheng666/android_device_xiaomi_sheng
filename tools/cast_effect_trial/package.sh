#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
top=$(realpath ../../..); platform=$top/out-sheng-abi32-sched-n34vm25g; product=$platform/target/product/sheng
j=$top/prebuilts/jdk/jdk21/linux-x86/bin
d=tools/cast_effect_trial; o=${1:?isolated build}; m=$o/module
cp=$o/app/classes:$platform/soong/.intermediates/frameworks/base/framework-minus-internal-res/android_common/jarjar/turbine/framework-minus-internal-res.jar:$top/prebuilts/sdk/current/public/android.jar
"$j/javac" -cp "$cp" -d "$o/test" "$d"/*.java interfaces/audio/ShengDolby/tests/{HvsHeadphones,ORealityRoute,ViperCure}Test.java
for t in Test HvsHeadphonesTest ORealityRouteTest ViperCureTest; do "$j/java" -ea -cp "$o/test:$cp" org.lineageos.sheng.dolby.$t; done
mkdir "$m"; cp -r "$d/module/." tools/pen_m80p_trial/module/META-INF "$m/"
mkdir -p "$m/payload/odm/lib64/soundfx" "$m/payload/product/priv-app/ShengDolby"
cp "$o"/*.so "$m/payload/odm/lib64/soundfx/"
cp "$o/app/ShengDolby.apk" "$m/payload/product/priv-app/ShengDolby/"
cd "$m"; chmod 755 *.sh META-INF/com/google/android/update-binary
for f in *.sh; do dash -n "$f"; done
for f in payload/odm/lib64/soundfx/*.so payload/product/priv-app/ShengDolby/ShengDolby.apk; do
 dest=${f#payload}; sha256sum "$f" >> payload.sha256
 echo "$(sha256sum "$product$dest" | cut -d' ' -f1)  $dest" >> stock.sha256
done
sed 's|  payload/|  /|' payload.sha256 > live.sha256
sha256sum -c payload.sha256
zip -qr "$o/Sheng-CastAudio-R2-v1.zip" *
unzip -tq "$o/Sheng-CastAudio-R2-v1.zip"; sha256sum "$o/Sheng-CastAudio-R2-v1.zip"
