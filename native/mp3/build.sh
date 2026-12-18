#!/bin/bash
# Builds libfasih_mp3.so (LAME encoder + JNI) for the app; copies it into app/src/main/jniLibs.
set -e
cd "$(dirname "$0")"
NDK_DIR="${ANDROID_NDK:-$ANDROID_HOME/ndk/25.1.8937393}"
"$NDK_DIR/ndk-build" -j"$(nproc)" NDK_PROJECT_PATH=. APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
  NDK_APPLICATION_MK="$PWD/jni/Application.mk"
for abi in arm64-v8a armeabi-v7a; do
  cp "libs/$abi/libfasih_mp3.so" "../../app/src/main/jniLibs/$abi/"
done
