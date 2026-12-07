#!/usr/bin/env bash
# Build libpairtls.so for the wireless-debugging pairing path.
# The Java class lives in com.henry.appmanager, so the JNI symbols in
# src/pair_tls.c must carry that package name (they are renamed from the
# com.henry.pairtest prototype).
#
# Usage: bash build_native.sh [arm64-v8a|x86_64|all]
set -euo pipefail
cd "$(dirname "$0")"

NDK="D:/deepcode_default/workbuddy/tools_dl/ndk/android-ndk-r28c"
WS="D:/deepcode_default/workbuddy/tools_dl/wolfssl-5.7.4-stable"
CLANG_WIN="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin"
SRC="src/pair_tls.c"

build_one() {
  local abi="$1" triple wsbuild
  case "$abi" in
    arm64-v8a) triple="aarch64-linux-android26"; wsbuild="build_arm64" ;;
    x86_64)    triple="x86_64-linux-android26";  wsbuild="build_x86_64" ;;
    *) echo "unknown ABI: $abi"; exit 1 ;;
  esac
  mkdir -p "lib/$abi"
  "$CLANG_WIN/$triple-clang" -shared -fPIC -Oz \
    -ffunction-sections -fdata-sections -I"$WS" -I"$WS/$wsbuild" \
    -o "lib/$abi/libpairtls.so" "$SRC" \
    -Wl,--whole-archive "$WS/$wsbuild/libwolfssl.a" -Wl,--no-whole-archive \
    -Wl,--gc-sections -Wl,--strip-all -llog -lm
  ls -l "lib/$abi/libpairtls.so" | awk '{printf "  %s %.0f KB\n", $9, $5/1024}'
}

case "${1:-all}" in
  all) build_one arm64-v8a; build_one x86_64 ;;
  *)   build_one "$1" ;;
esac
