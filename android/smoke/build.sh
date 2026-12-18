#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
tools="$sdk/build-tools/36.0.0"
jar="$sdk/platforms/android-34/android.jar"
export PATH="$tools:$PATH"
work=$(mktemp -d "$PWD/build/check.XXXXXXXX")
mkdir -p "$work/classes"
classes=$(ls -td build/apk.*/classes | head -1)
aapt2 link -I "$jar" --manifest smoke/AndroidManifest.xml -o "$work/base.apk"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$jar:$tools/core-lambda-stubs.jar" -cp "$classes" -d "$work/classes" smoke/Smoke.java
d8 --min-api 28 --lib "$jar" --classpath "$classes" --output "$work" "$work"/classes/local/caradb/forward/*.class
(cd "$work"; zip -q -X base.apk classes.dex)
zipalign -p -f 4 "$work/base.apk" "$work/aligned.apk"
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out build/check.apk "$work/aligned.apk"
