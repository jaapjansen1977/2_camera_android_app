#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT}}"
tools="$sdk/build-tools/35.0.0"
platform="$sdk/platforms/android-35/android.jar"
mkdir -p build/classes build/dex
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -o build/base.apk
mapfile -t sources < <(find src -name '*.java' -print)
javac --release 11 -classpath "$platform" -d build/classes "${sources[@]}"
(cd build/classes && zip -qr ../classes.jar .)
"$tools/d8" --min-api 29 --lib "$platform" --output build/dex build/classes.jar
zip -j build/base.apk build/dex/classes.dex
"$tools/zipalign" -f -p 4 build/base.apk build/aligned.apk
key="${TWOCAM_KEYSTORE:-build/test-signing.jks}"
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -keypass android \
        -alias twocam -dname 'CN=Two Camera Prototype' -keyalg RSA -keysize 2048 -validity 3650
fi
"$tools/apksigner" sign --ks "$key" --ks-key-alias twocam --ks-pass pass:android \
    --key-pass pass:android --out build/TweeCameras.apk build/aligned.apk
"$tools/apksigner" verify --verbose build/TweeCameras.apk
