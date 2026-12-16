#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
base=$(realpath ../../../../..)
export JAVA_HOME=$base/prebuilts/jdk/jdk21/linux-x86
sdk=$base/prebuilts/sdk
export PATH=$JAVA_HOME/bin:$sdk/tools/linux/bin:$PATH
export LD_LIBRARY_PATH=$sdk/tools/linux/lib64
api=$sdk/35/public/android.jar
export OUT_DIR=$(mktemp -d "$HOME/sheng-pixelos/pen-trace.XXXXXXXX")
echo "$OUT_DIR"
o=$OUT_DIR
mkdir "$o/classes"
aapt2 compile --dir res -o "$o/res.zip"
aapt2 link -I "$api" --manifest AndroidManifest.xml -o "$o/base.apk" "$o/res.zip"
javac -encoding UTF-8 --release 11 -cp "$api" -d "$o/classes" Main.java Trace.java Raw.java
jar cf "$o/app.jar" -C "$o/classes" .
java -cp "$sdk/tools/linux/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$api" --output "$o" "$o/app.jar"
(cd "$o" && zip -q base.apk classes.dex)
zipalign -f 4 "$o/base.apk" "$o/aligned.apk"
umask 077
key=$HOME/.local/share/sheng-pentrace
mkdir -p "$key"
if [ ! -e "$key/key.p12" ]; then
 openssl rand -hex 24 >"$key/password"
 keytool -genkeypair -alias probe -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=Sheng Pen Trace Local' -keystore "$key/key.p12" -storepass:file "$key/password"
fi
apk=$o/ShengPenTrace-2.0.apk
java -jar "$sdk/tools/linux/lib/apksigner.jar" sign --ks "$key/key.p12" --ks-pass file:"$key/password" --out "$apk" "$o/aligned.apk"
java -jar "$sdk/tools/linux/lib/apksigner.jar" verify --verbose "$apk"
zipalign -c 4 "$apk"
aapt2 dump badging "$apk" | grep -E 'package:|application-label:|launchable-activity|SdkVersion|sdkVersion|uses-permission'
sha256sum "$apk"
ndk=$HOME/.cache/skyward-tools/android-ndk-r29/toolchains/llvm/prebuilt/linux-x86_64/bin
cp -r module "$o/diag"
"$ndk/aarch64-linux-android29-clang" -O2 -Wall -Wextra -Werror -fPIE -pie -Wl,-z,max-page-size=16384 penread.c -o "$o/diag/penread"
gcc -Wall -Wextra -Werror -DTEST penread.c -o "$o/filters"
"$o/filters"
(cd "$o/diag"; sha256sum penread > SHA256SUMS; zip -q "$o/ShengPen-NVT-2.0.zip" module.prop customize.sh skip_mount penread SHA256SUMS)
sha256sum "$o/ShengPen-NVT-2.0.zip"
javac -cp "$o/classes" -d "$o/check" TraceTest.java
java -ea -cp "$o/classes:$o/check" org.sheng.pentrace.TraceTest
unzip -q "$o/ShengPen-NVT-2.0.zip" -d "$o/verify"
(cd "$o/verify"; dash -n customize.sh; sha256sum -c SHA256SUMS; file penread; test ! -f service.sh; test ! -f post-fs-data.sh)
