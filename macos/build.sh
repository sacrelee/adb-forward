#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app=build/ADBForward.app
mkdir -p build/cache "$app/Contents/MacOS" "$app/Contents/Helpers"
cc -mmacosx-version-min=14.0 -Os -Wall -Wextra Sources/AskPass.c -o build/AskPass
codesign --force --sign - build/AskPass
mv build/AskPass "$app/Contents/Helpers/AskPass"
swiftc -target "$(uname -m)-apple-macosx14.0" -module-cache-path build/cache \
  -swift-version 5 -file-prefix-map "$PWD"=. -O -whole-module-optimization \
  Sources/*.swift -o build/ADBForward
strip -x build/ADBForward
mv build/ADBForward "$app/Contents/MacOS/ADBForward"
cp Info.plist "$app/Contents/Info.plist"
plutil -lint "$app/Contents/Info.plist"
codesign --force --sign - "$app"
codesign --verify --strict "$app"
echo "$app"
