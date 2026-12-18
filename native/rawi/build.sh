#!/bin/sh
# Builds libfasih_rawi.so for the app's two ABIs into app/src/main/jniLibs.
# usage: native/rawi/build.sh [path to the Android NDK]   (default: $ANDROID_NDK_HOME, NDK 25.1.8937393)
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
NDK=${1:-${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/android-sdk}/ndk/25.1.8937393}}
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
[ -x "$BIN/clang" ] || { echo "Android NDK not found at $NDK" >&2; exit 1; }

# Same output on every build: no build id, no paths of this machine; 16 KB pages for Android 15 and later; common-page-size stays at the default so the RELRO region ends inside the last 4 KB page (a 16 KB common page made dlopen fail with "can't enable GNU RELRO protection" on 4 KB-page devices).
COMMON="-O3 -fPIC -shared -std=c99 -fvisibility=hidden -Wall -Wextra -ffunction-sections -fdata-sections \
 -ffile-prefix-map=$ROOT=. -Wl,--gc-sections -Wl,--build-id=none -Wl,-z,max-page-size=16384 \
 -Wl,-soname,libfasih_rawi.so"

build() { # abi target extra-flags
    out="$ROOT/app/src/main/jniLibs/$1"
    mkdir -p "$out"
    # shellcheck disable=SC2086
    "$BIN/clang" --target="$2" $3 $COMMON -o "$out/libfasih_rawi.so" "$HERE/rawi.c" "$HERE/rawi_jni.c" -lm
    "$BIN/llvm-strip" --strip-unneeded "$out/libfasih_rawi.so"
    echo "$out/libfasih_rawi.so"
}

build arm64-v8a aarch64-linux-android21 ""
build armeabi-v7a armv7a-linux-androideabi21 "-march=armv7-a -mfpu=neon -mfloat-abi=softfp -mthumb"
