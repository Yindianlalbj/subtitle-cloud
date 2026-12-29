#!/bin/bash
# 手动编译打包（不用 Gradle）：aapt2 + javac + d8 + zipalign + apksigner
set -e
SDK=$HOME/android-sdk
JDK=$HOME/jdk17
export PATH="$JDK/bin:$PATH"
export JAVA_HOME="$JDK"
APP=$HOME/workspace/subtitle-app/app
OUT=$HOME/workspace/subtitle-app/build-out
rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex"

AAPT2=$SDK/build-tools/34.0.0/aapt2
D8=$SDK/build-tools/34.0.0/d8
ZIPALIGN=$SDK/build-tools/34.0.0/zipalign
APKSIGNER=$SDK/build-tools/34.0.0/apksigner

# 1) 编译资源
"$AAPT2" compile --dir "$APP/src/main/res" -o "$OUT/compiled.zip"
# 2) 链接资源，生成 APK 骨架 + R.java
"$AAPT2" link -o "$OUT/unsigned.apk" \
  -I "$SDK/platforms/android-34/android.jar" \
  --manifest "$APP/src/main/AndroidManifest.xml" \
  --java "$OUT" \
  "$OUT/compiled.zip" \
  --auto-add-overlay
# 3) 编译 Java
"$JDK/bin/javac" -encoding UTF-8 -source 17 -target 17 -nowarn \
  -cp "$SDK/platforms/android-34/android.jar" \
  -d "$OUT/classes" \
  $(find "$APP/src/main/java" -name "*.java") "$OUT/com/xiaobanjiu/subtitle/R.java"
# 4) dex
"$D8" --lib "$SDK/platforms/android-34/android.jar" \
  --output "$OUT/dex" $(find "$OUT/classes" -name "*.class")
# 5) 把 dex 装进 APK
cd "$OUT/dex" && zip -q -r "$OUT/unsigned.apk" classes.dex && cd - >/dev/null
# 6) 对齐 + 签名（debug key）
"$ZIPALIGN" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ ! -f "$HOME/.android/debug.keystore" ]; then
  mkdir -p "$HOME/.android"
  "$JDK/bin/keytool" -genkeypair -v -keystore "$HOME/.android/debug.keystore" \
    -storepass android -alias androiddebugkey -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$APKSIGNER" sign --ks "$HOME/.android/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/subtitle-cloud-1.2.apk" "$OUT/aligned.apk"
"$APKSIGNER" verify "$OUT/subtitle-cloud-1.2.apk" && echo "签名验证通过"
ls -lh "$OUT/subtitle-cloud-1.2.apk"
