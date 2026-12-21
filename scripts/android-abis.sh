#!/usr/bin/env bash

HOLO_ABIS=(armeabi-v7a arm64-v8a)

# Sets the NDK and OpenSSL parameters for one application ABI.
holo_android_abi() {
  ABI_API=21
  ABI_CMAKE=()
  case "$1" in
    armeabi-v7a)
      ABI_API=16
      ABI_OPENSSL=android-arm
      ABI_CMAKE+=(-DANDROID_ARM_NEON=TRUE)
      ;;
    arm64-v8a) ABI_OPENSSL=android-arm64 ;;
    *) return 1 ;;
  esac
}
