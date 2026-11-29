#!/usr/bin/env bash
# Builds TV Home (launcher/build/tvhome.apk) with the plain Android SDK tools: no Gradle.
# Needs: JDK 17+, ANDROID_HOME with platforms;android-34 and build-tools;34.0.0.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-34/android.jar"
OUT=build
KEYSTORE="${KEYSTORE:-tvhome.keystore}"

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$JAR"; do
  [ -e "$f" ] || { echo "Missing $f (set ANDROID_HOME)"; exit 1; }
done

rm -rf "$OUT" && mkdir -p "$OUT"/{res,classes,dex,gen}

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o "$OUT/unsigned.apk" \
  --java "$OUT/gen" --min-sdk-version 23 --target-sdk-version 34 "$OUT/res.zip"

javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$JAR" -classpath "$JAR:$BT/core-lambda-stubs.jar" \
  -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')

"$BT/d8" --release --min-api 23 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q -j ../unsigned.apk classes.dex)

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  # Personal signing key. Keep this file: Android only accepts updates signed with the same key.
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias tvhome \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=TV Home" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/tvhome.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/tvhome.apk"
echo "Built $(pwd)/$OUT/tvhome.apk ($(du -h "$OUT/tvhome.apk" | cut -f1))"
