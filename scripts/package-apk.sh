#!/usr/bin/env bash
# Build a debug-key-signed APK from the precompiled Android native libraries.
set -euo pipefail

if [[ $# != 2 ]]; then
  echo 'Usage: bash scripts/package-apk.sh <directory containing ABI folders> <output.apk>' >&2
  exit 2
fi
native_libs=$(cd "$1" && pwd)
output=$2
[[ "$output" == /* ]] || output="$PWD/$output"

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$root"
source scripts/android-abis.sh
libraries=(libtdjson.so libtdjni.so libwarp_jni.so)
for abi in "${HOLO_ABIS[@]}"; do
  for library in "${libraries[@]}"; do
    if [[ ! -s "$native_libs/$abi/$library" ]]; then
      echo "Missing native library: $abi/$library" >&2
      exit 1
    fi
  done
done

raw_id="${TG_API_ID:-}"
api_hash="${TG_API_HASH:-}"
if [[ -z "$raw_id" && -z "$api_hash" ]]; then
  echo 'Warning: TG_API_ID and TG_API_HASH are unset; this APK will not be able to sign in to Telegram.' >&2
  api_id=0
else
  if ! [[ "$raw_id" =~ ^[0-9]{1,10}$ && "$api_hash" =~ ^[0-9a-fA-F]{32}$ ]]; then
    echo 'Set both TG_API_ID and TG_API_HASH to the credentials from my.telegram.org.' >&2
    exit 1
  fi
  api_id=$((10#$raw_id))
  if (( api_id < 1 || api_id > 2147483647 )); then
    echo 'TG_API_ID must be a positive 32-bit integer.' >&2
    exit 1
  fi
fi

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME or ANDROID_SDK_ROOT}}"
min_sdk=$(awk '$1 == "minSdkVersion" {print $2}' app/build.gradle)
target_sdk=$(awk '$1 == "targetSdkVersion" {print $2}' app/build.gradle)
compile_sdk=$(awk '$1 == "compileSdkVersion" {print $2}' app/build.gradle)
version_code=$(awk '$1 == "versionCode" {print $2}' app/build.gradle)
version_name=$(awk -F '"' '/^[[:space:]]*versionName / {print $2}' app/build.gradle)
build_tools=$(awk -F '"' '/^[[:space:]]*buildToolsVersion / {print $2}' app/build.gradle)
tools="$sdk/build-tools/$build_tools"
android_jar="$sdk/platforms/android-$compile_sdk/android.jar"

work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/hologram-apk.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
gen="$work/gen"
classes="$work/classes"
dex="$work/dex"
stage="$work/stage"
mkdir -p "$gen/org/hologram/messenger" "$classes" "$dex" "$stage/lib" "$(dirname "$output")"
for abi in "${HOLO_ABIS[@]}"; do
  mkdir -p "$stage/lib/$abi"
  for library in "${libraries[@]}"; do
    cp "$native_libs/$abi/$library" "$stage/lib/$abi/"
  done
done

cat > "$gen/org/hologram/messenger/BuildConfig.java" <<EOF
package org.hologram.messenger;
public final class BuildConfig {
    public static final boolean DEBUG = false;
    public static final String APPLICATION_ID = "org.hologram.messenger";
    public static final String BUILD_TYPE = "release";
    public static final int VERSION_CODE = ${version_code};
    public static final String VERSION_NAME = "${version_name}";
    public static final int TG_API_ID = ${api_id};
    public static final String TG_API_HASH = "${api_hash}";
}
EOF

"$tools/aapt2" compile --dir app/src/main/res -o "$work/resources.zip"
"$tools/aapt2" link -I "$android_jar" --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version "$min_sdk" --target-sdk-version "$target_sdk" --version-code "$version_code" \
  --version-name "$version_name" --java "$gen" -o "$work/base-resources.apk" "$work/resources.zip"
find app/src/main/java "$gen" -name '*.java' > "$work/sources.list"
javac --release 8 -encoding UTF-8 -classpath "$android_jar" -d "$classes" @"$work/sources.list"
find "$classes" -name '*.class' > "$work/classes.list"
"$tools/d8" --release --min-api "$min_sdk" --lib "$android_jar" --output "$dex" @"$work/classes.list"

unzip -qo "$work/base-resources.apk" -d "$stage"
cp "$dex"/*.dex "$stage/"
(
  cd "$stage"
  zip -q -0 "$work/unaligned.apk" AndroidManifest.xml resources.arsc
  zip -qr -9 "$work/unaligned.apk" res lib classes*.dex
)
"$tools/zipalign" -f 4 "$work/unaligned.apk" "$work/aligned.apk"

keystore="$HOME/.android/debug.keystore"
if [[ ! -f "$keystore" ]]; then
  mkdir -p "$(dirname "$keystore")"
  keytool -genkeypair -keystore "$keystore" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US'
fi
"$tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --ks-key-alias androiddebugkey \
  --key-pass pass:android --v1-signing-enabled true --v2-signing-enabled true \
  --out "$output" "$work/aligned.apk"
"$tools/apksigner" verify --verbose --min-sdk-version "$min_sdk" "$output"
sha256sum "$output"
