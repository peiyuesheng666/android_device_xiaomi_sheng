#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
base=$(realpath ../../../../../..)
export JAVA_HOME=$base/prebuilts/jdk/jdk21/linux-x86
sdk=$base/prebuilts/sdk
export PATH=$JAVA_HOME/bin:$sdk/tools/linux/bin:$PATH
export LD_LIBRARY_PATH=$sdk/tools/linux/lib64
api=$sdk/35/public/android.jar
export OUT_DIR=$(mktemp -d "$HOME/sheng-pixelos/m80p-apk.XXXXXXXX")
echo "$OUT_DIR"
o=$OUT_DIR
mkdir "$o/classes"
aapt2 compile --dir ../../pen_trace/res -o "$o/res.zip"
aapt2 link -I "$api" --manifest AndroidManifest.xml -o "$o/base.apk" "$o/res.zip"
javac -encoding UTF-8 --release 11 -cp "$api" -d "$o/classes" Main.java
jar cf "$o/app.jar" -C "$o/classes" .
java -cp "$sdk/tools/linux/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$api" --output "$o" "$o/app.jar"
mkdir "$o/assets"; python3 generate.py "$o/assets/trial.sh"; (cd "$o" && zip -q base.apk classes.dex assets/trial.sh)
zipalign -f 4 "$o/base.apk" "$o/aligned.apk"
umask 077
key=$HOME/.local/share/sheng-pentrace
mkdir -p "$key"
if [ ! -e "$key/key.p12" ]; then
 openssl rand -hex 24 >"$key/password"
 keytool -genkeypair -alias probe -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=Sheng Pen Trace Local' -keystore "$key/key.p12" -storepass:file "$key/password"
fi
apk=$o/ShengM80p-Root-1.0.apk
java -jar "$sdk/tools/linux/lib/apksigner.jar" sign --ks "$key/key.p12" --ks-pass file:"$key/password" --out "$apk" "$o/aligned.apk"
java -jar "$sdk/tools/linux/lib/apksigner.jar" verify --verbose "$apk"
zipalign -c 4 "$apk"
aapt2 dump badging "$apk" | grep -E 'package:|application-label:|launchable-activity|SdkVersion|sdkVersion|uses-permission'
sha256sum "$apk"
