#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
jar="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platforms/android-34/android.jar"
mkdir -p build/tests
javac -cp "$jar" -d build/tests src/AdbControl.java src/Preset.java tests/AdbControlTest.java
java -cp "build/tests:$jar" local.caradb.forward.AdbControlTest "$@"
