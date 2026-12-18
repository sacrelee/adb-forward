#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
mkdir -p build
sdk=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
ndk=${ANDROID_NDK_HOME:-"$sdk/ndk/28.2.13676358"}

tools="$sdk/build-tools/36.0.0"
jar="$sdk/platforms/android-34/android.jar"
export PATH="$tools:$PATH"
[[ -r "$jar" && -x "$tools/aapt2" ]] || { echo "Set ANDROID_HOME with platform 34 and Build Tools 36.0.0" >&2; exit 1; }
cc="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android28-clang"
[[ -x "$cc" ]] || { echo "Set ANDROID_NDK_HOME to an installed macOS NDK" >&2; exit 1; }
command -v go >/dev/null || { echo "Install Go and place it on PATH" >&2; exit 1; }
work=$(mktemp -d "$PWD/build/apk.XXXXXXXX")
mkdir -p "$work"/{gen,classes,assets/licenses,lib/arm64-v8a}
(
 cd engine
 go mod verify
 export CGO_ENABLED=1 GOOS=android GOARCH=arm64
 export CC="$cc"
 go build -trimpath -buildvcs=false -ldflags='-s -w -buildid=' -o "$work/lib/arm64-v8a/libcaradb.so" .
 go list -deps -f '{{with .Module}}{{.Dir}}{{end}}' . | sort -u | while read -r dir; do
   if [[ -f "$dir/LICENSE" ]]; then
      cp "$dir/LICENSE" "$work/assets/licenses/$(basename "$dir").txt"
   fi
 done
 cp "$(go env GOROOT)/LICENSE" "$work/assets/licenses/Go.txt"
)
name=local.caradb.forward
apk=build/CarADBForward-1.3-arm64.apk
manifest=AndroidManifest.xml
preset=${CARADB_PRESET:-}
if [[ ${CARADB_VEHICLE:-0} == 1 ]]; then
  name=local.caradb.forward.vehicle
  apk=build/CarADBForward-1.3-vehicle-arm64.apk
  signing=../.private/signing
  pk8=${CARADB_PLATFORM_PK8:-}
  if [[ -z "$pk8" && -r "$signing/platform.pk8.path" ]]; then pk8=$(<"$signing/platform.pk8.path"); fi
  pem=${CARADB_PLATFORM_PEM:-}
  if [[ -z "$pem" && -r "$signing/platform.pem.path" ]]; then pem=$(<"$signing/platform.pem.path"); fi
  [[ -f "$pk8" && -f "$pem" ]] || { echo "Platform signing material unavailable"; exit 1; }
  manifest="$work/AndroidManifest.xml"
  sed -e 's/android:versionCode=/android:sharedUserId="android.uid.system" android:versionCode=/' \
      -e 's|<uses-sdk |<uses-permission android:name="android.permission.WRITE_SECURE_SETTINGS"/> <uses-sdk |' \
      -e 's/android:label="ADB Forward"/android:label="ADB Forward 车机"/' AndroidManifest.xml >"$manifest"
fi
if [[ -n "$preset" ]]; then
  python3 - "$preset" "$work/assets/preset.json" <<'PYTHON'
import base64, ipaddress, json, re, sys
data=json.load(open(sys.argv[1]))
if set(data)!={'address','host','gateway','identity','endpoint'}: raise ValueError("Unexpected preset fields")
for k in ['address','host']: ipaddress.IPv4Address(data[k])
for k in ['gateway','identity']:
    if len(base64.b64decode(data[k],validate=True))!=32: raise ValueError("Expected WG public key")
domain,port=data['endpoint'].rsplit(':',1)
if not re.fullmatch('[A-Za-z0-9.-]+',domain) or not port.isdigit() or not 0<int(port)<65536:
    raise ValueError("Invalid endpoint")
with open(sys.argv[2],'x') as output: json.dump(data,output)
PYTHON
fi
aapt2 compile --dir res -o "$work/res.zip"
aapt2 link -I "$jar" --manifest "$manifest" --rename-manifest-package "$name" --java "$work/gen" -A "$work/assets" -o "$work/unsigned.apk" "$work/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$jar:$tools/core-lambda-stubs.jar" -d "$work/classes" src/*.java "$work"/gen/local/caradb/forward/R.java
d8 --min-api 28 --lib "$jar" --output "$work" "$work"/classes/local/caradb/forward/*.class
(cd "$work"; zip -q -X unsigned.apk classes.dex lib/arm64-v8a/libcaradb.so)
zipalign -p -f 4 "$work/unsigned.apk" "$work/aligned.apk"
if [[ ${CARADB_VEHICLE:-0} == 1 ]]; then
  apksigner sign --key "$pk8" --cert "$pem" --v1-signing-enabled true --v2-signing-enabled true --out "$work/signed.apk" "$work/aligned.apk"
  digest=$(openssl x509 -in "$pem" -outform DER | shasum -a 256 | awk '{print $1}')
  apksigner verify --print-certs "$work/signed.apk" > "$work/certs"
  grep -Fxq "Signer #1 certificate SHA-256 digest: $digest" "$work/certs"
  aapt dump xmltree "$work/signed.apk" AndroidManifest.xml > "$work/manifest"
  grep -Fq android.uid.system "$work/manifest"
  grep -Fq android.permission.WRITE_SECURE_SETTINGS "$work/manifest"
else
  if [[ -n "${CARADB_KEYSTORE:-}" ]]; then
    : "${CARADB_STORE_PASS:?Set CARADB_STORE_PASS for the supplied keystore}"
  fi
  export CARADB_STORE_PASS=${CARADB_STORE_PASS:-android}
  apksigner sign --ks "${CARADB_KEYSTORE:-$HOME/.android/debug.keystore}" --ks-pass env:CARADB_STORE_PASS --out "$work/signed.apk" "$work/aligned.apk"
fi
apksigner verify --verbose "$work/signed.apk"
aapt dump badging "$work/signed.apk" > "$work/badging"
grep -Fq "package: name='$name' " "$work/badging"
grep -E 'package:|sdkVersion|targetSdkVersion|native-code' "$work/badging"
cp "$work/signed.apk" "$apk"
