#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:?ANDROID_HOME required}"
BT="$SDK/build-tools/35.0.0"
ANDROID="$SDK/platforms/android-35/android.jar"
OUT="$(pwd)/out"
rm -rf "$OUT"
mkdir -p "$OUT"/{stubs,classes,test,dex}
javac --release 8 -d "$OUT/test" src/com/sockc/motodash/capture/Policy.java tests/PolicyTest.java
java -cp "$OUT/test" com.sockc.motodash.capture.PolicyTest
javac --release 8 -d "$OUT/stubs" $(find stubs -name '*.java')
jar cf "$OUT/xposed-compile-only.jar" -C "$OUT/stubs" .
javac --release 8 -cp "$ANDROID:$OUT/xposed-compile-only.jar" -d "$OUT/classes" $(find src -name '*.java')
jar cf "$OUT/app.jar" -C "$OUT/classes" .
"$BT/d8" --min-api 26 --lib "$ANDROID" --classpath "$OUT/xposed-compile-only.jar" --output "$OUT/dex" "$OUT/app.jar"
"$BT/aapt2" compile --dir res -o "$OUT/resources.zip"
"$BT/aapt2" link -I "$ANDROID" --manifest AndroidManifest.xml -A assets -R "$OUT/resources.zip" --auto-add-overlay -o "$OUT/unsigned.apk"
[[ "$(unzip -p "$OUT/unsigned.apk" assets/xposed_init)" == "com.sockc.motodash.capture.Bootstrap" ]]
"$BT/aapt2" dump xmltree "$OUT/unsigned.apk" --file AndroidManifest.xml > "$OUT/manifest.txt"
grep -Fq xposedscope "$OUT/manifest.txt"
echo "PASS: Xposed entry asset and recommended scope packaged"
(cd "$OUT/dex" && zip -q -j "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/dexdump" "$OUT/dex/classes.dex" > "$OUT/dexdump.txt"
grep -Fq "Lcom/sockc/motodash/capture/CaptureHook;" "$OUT/dexdump.txt"
if grep -E "Class descriptor.*Lde/robv/android/xposed/" "$OUT/dexdump.txt"; then echo "Xposed stubs packaged incorrectly"; exit 1; fi
echo "PASS: app only, Xposed signatures compile-only"
