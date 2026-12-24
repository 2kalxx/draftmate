#!/usr/bin/env bash
# Builds DraftMate.apk. Needs: JDK 11+, aapt, dalvik-exchange, zipalign, apksigner (all in Ubuntu's apt) and curl.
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
dalvik-exchange --dex --min-sdk-version=26 --output=build/classes.dex build/all
(cd build && aapt add raw.apk classes.dex >/dev/null)
(cd libs && aapt add ../build/raw.apk lib/*/*.so >/dev/null)
zipalign -f -p 4 build/raw.apk build/aligned.apk
[ -f signing.jks ] || keytool -genkeypair -keystore signing.jks -storepass draftmate -keypass draftmate -alias dm -keyalg RSA -keysize 2048 -validity 10000 -dname CN=DraftMate
apksigner sign --ks signing.jks --ks-pass pass:draftmate --min-sdk-version 26 --out DraftMate.apk build/aligned.apk
apksigner verify --min-sdk-version 26 DraftMate.apk && ls -l DraftMate.apk
