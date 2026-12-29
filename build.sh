#!/usr/bin/env bash
# Builds DraftMate.apk. Needs: JDK 11+, curl, and aapt, d8, zipalign, apksigner (Android build tools) on the PATH.
# KS_PASS_FILE: file with the signing password, which only the owner has. It unlocks keystore.enc. Never create another key:
# Android refuses updates signed with a different one.
: "${KS_PASS_FILE:?file with the signing password}"
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_JAR:-$HOME/.cache/draftmate/android.jar}"
if [ ! -s "$SDK" ]; then
  mkdir -p "$(dirname "$SDK")"
  curl -fsSL -o "$SDK" https://repo1.maven.org/maven2/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar
fi
ORT=1.20.0
if [ ! -d libs/lib/arm64-v8a ]; then
  rm -rf libs; mkdir -p libs/x libs/lib
  AAR="${ORT_AAR:-libs/ort.aar}"
  [ -s "$AAR" ] || curl -fsSL --retry 5 --retry-all-errors -o "$AAR" "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/$ORT/onnxruntime-android-$ORT.aar"
  unzip -q "$AAR" -d libs/x; mv libs/x/jni/arm64-v8a libs/x/jni/armeabi-v7a libs/lib/; mkdir libs/ort; (cd libs/ort && unzip -q ../x/classes.jar 'ai/*')
fi
rm -rf build DraftMate.apk; mkdir -p build/gen build/classes
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -A assets -0 onnx -I "$SDK" -F build/raw.apk
javac -nowarn -Xlint:-options --release 8 -classpath "$SDK:libs/ort" -d build/classes $(find src third_party build/gen -name '*.java')
cp -r libs/ort build/all; cp -r build/classes/. build/all/ # own classes replace the patched one
(cd build/all && jar cf ../all.jar .)
d8 --release --min-api 26 --lib "$SDK" --output build build/all.jar
(cd build && aapt add raw.apk classes.dex >/dev/null)
(cd libs && aapt add ../build/raw.apk lib/*/*.so >/dev/null)
zipalign -f -p 4 build/raw.apk build/aligned.apk
KS=$(mktemp); trap 'rm -f "$KS"' EXIT
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -in keystore.enc -out "$KS" -pass "file:$KS_PASS_FILE"
apksigner sign --ks "$KS" --ks-pass "file:$KS_PASS_FILE" --min-sdk-version 26 --out DraftMate.apk build/aligned.apk
apksigner verify --min-sdk-version 26 DraftMate.apk && ls -l DraftMate.apk
