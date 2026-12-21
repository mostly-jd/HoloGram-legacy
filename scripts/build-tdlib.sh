#!/usr/bin/env bash
# Cross-compile OpenSSL and TDLib for the ABIs shipped by HoloGram.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$root/scripts/android-abis.sh"
tdlib_revision=13dc0eb1222c037858df722cb0141ec436bb23b2 # TDLib 1.8.72
openssl_sha256=cf3098950cb4d853ad95c0841f1f9c6d3dc102dccfcacd521d93925208b76ac8
build_revision="$tdlib_revision-$openssl_sha256-r21e-16k"
force=0
if [[ ${1:-} == --force ]]; then force=1; shift; fi
if [[ $# == 0 ]]; then set -- "${HOLO_ABIS[@]}"; fi

abis=()
for abi in "$@"; do
  holo_android_abi "$abi" || { echo "Unsupported HoloGram ABI: $abi" >&2; exit 1; }
  output="$root/app/libs/$abi"
  if [[ $force == 1 || ! -s "$output/libtdjson.so" || ! -s "$output/tdlib.revision" || $(cat "$output/tdlib.revision") != "$build_revision" ]]; then
    abis+=("$abi")
  fi
done
if [[ ${#abis[@]} == 0 ]]; then
  echo "Using the pinned TDLib libraries in app/libs."
  exit 0
fi

: "${ANDROID_HOME:=${ANDROID_SDK_ROOT:-}}"
: "${ANDROID_NDK_ROOT:=${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_NDK_ROOT}/ndk/21.4.7075529}"
export ANDROID_NDK_ROOT ANDROID_NDK_HOME="$ANDROID_NDK_ROOT" ANDROID_NDK="$ANDROID_NDK_ROOT"
case "$(uname -s)" in
  Linux) ndk_host=linux-x86_64 ;;
  Darwin) ndk_host=darwin-x86_64 ;;
  *) echo "Run this script on Linux, macOS, or WSL." >&2; exit 1 ;;
esac
toolchain="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake"
[[ -f "$toolchain" ]] || { echo "Install Android NDK r21e or set ANDROID_NDK_ROOT." >&2; exit 1; }
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$ndk_host/bin:$PATH"
jobs="${HOLO_NATIVE_JOBS:-$(nproc 2>/dev/null || sysctl -n hw.ncpu)}"
work="$(mktemp -d "${TMPDIR:-/tmp}/hologram-tdlib.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT

curl -fsSL --retry 3 https://www.openssl.org/source/old/1.1.1/openssl-1.1.1w.tar.gz -o "$work/openssl.tar.gz" \
  || curl -fsSL --retry 3 https://github.com/openssl/openssl/releases/download/OpenSSL_1_1_1w/openssl-1.1.1w.tar.gz -o "$work/openssl.tar.gz"
(
  cd "$work"
  if command -v sha256sum >/dev/null; then
    printf '%s  openssl.tar.gz\n' "$openssl_sha256" | sha256sum -c -
  else
    printf '%s  openssl.tar.gz\n' "$openssl_sha256" | shasum -a 256 -c -
  fi
)
git init -q "$work/td"
git -C "$work/td" fetch -q --depth 1 https://github.com/tdlib/td.git "$tdlib_revision"
git -C "$work/td" checkout -q --detach FETCH_HEAD
cmake -S "$work/td" -B "$work/td-host" -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build "$work/td-host" --target prepare_cross_compiling --parallel "$jobs"

for abi in "${abis[@]}"; do
  holo_android_abi "$abi"
  echo "Building TDLib for $abi (Android API $ABI_API)"
  ssl="$work/ssl-$abi"
  mkdir -p "$ssl"
  tar -xf "$work/openssl.tar.gz" -C "$ssl" --strip-components=1
  (
    cd "$ssl"
    ./Configure "$ABI_OPENSSL" "-D__ANDROID_API__=$ABI_API" no-shared no-tests --prefix="$ssl/out"
    make -j"$jobs" build_libs
    make install_dev
  )
  linker=""
  if [[ "$abi" != armeabi-v7a ]]; then linker="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"; fi
  cross="$work/td-$abi"
  cmake -S "$work/td" -B "$cross" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$toolchain" -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$ABI_API" \
    -DANDROID_STL=c++_static "${ABI_CMAKE[@]}" -DCMAKE_SHARED_LINKER_FLAGS="$linker" \
    -DCMAKE_BUILD_TYPE=MinSizeRel -DTD_ENABLE_JNI=OFF \
    -DOPENSSL_ROOT_DIR="$ssl/out" -DOPENSSL_INCLUDE_DIR="$ssl/out/include" \
    -DOPENSSL_CRYPTO_LIBRARY="$ssl/out/lib/libcrypto.a" -DOPENSSL_SSL_LIBRARY="$ssl/out/lib/libssl.a"
  cmake --build "$cross" --target tdjson --parallel "$jobs"
  llvm-strip --strip-unneeded "$cross/libtdjson.so"
  output="$root/app/libs/$abi"
  mkdir -p "$output"
  cp "$cross/libtdjson.so" "$output/libtdjson.so"
  printf '%s\n' "$build_revision" > "$output/tdlib.revision"
done
