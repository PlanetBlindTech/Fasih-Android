#!/bin/bash
# build_android.sh <ndk> <out>: libfasih_neural.so for 64- and 32-bit ARM phones, Android 5 and later. Needs Rust with
# the targets aarch64-linux-android and armv7-linux-androideabi for the text rules of Phonon (text_rules/).
set -euo pipefail
NDK=$1; OUT=$2; mkdir -p "$OUT"; cd "$(dirname "$0")"
TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
RT=${RT:-$OUT/rt}
COMMON="-DFN_TEXT_RULES -std=c++17 -O3 -fPIC -fno-math-errno -ffp-contract=off -fvisibility=hidden -fvisibility-inlines-hidden -ffunction-sections -fdata-sections -fstack-protector-strong -D_FORTIFY_SOURCE=2 -Wall -Wextra -Iinclude -Isrc"
echo "{ global: fn_*; Java_*; local: *; };" > "$OUT/exports.map"
for ABI in arm64-v8a armeabi-v7a; do
  D=$OUT/$ABI; mkdir -p "$D/obj"
  [ $ABI = arm64-v8a ] && T=aarch64-linux-android || T=armv7-linux-androideabi
  LIB=$RT/$T/release/libtext_rules.a
  (cd text_rules && CARGO_TARGET_DIR=$RT cargo rustc --quiet --release --crate-type staticlib --target $T)
  if [ $ABI = arm64-v8a ]; then CXX=$TC/aarch64-linux-android21-clang++; BASE="-march=armv8-a"; DOT="-march=armv8.2-a+dotprod"; NEON="$BASE"; FP16="-march=armv8.2-a+dotprod+fp16"
  # the code outside the kernels must also run on the few 32-bit phones without NEON
  else CXX=$TC/armv7a-linux-androideabi21-clang++; BASE="-march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16 -mthumb"; NEON="-march=armv7-a -mfloat-abi=softfp -mfpu=neon"; FP16="$BASE"; DOT="-march=armv8.2-a+dotprod -mfloat-abi=softfp -mfpu=neon-fp-armv8"; fi
  for f in src/*.cpp; do
    n=$(basename $f .cpp)
    X=$BASE; [ $n = kernels_neon ] && X=$NEON; [ $n = kernels_dotprod ] && X=$DOT; [ $n = kernels_fp16 ] && X=$FP16
    case $n in frontend|sound_rules|model_file) X="$X -Os";; esac              # they read text and files: small rather than fast
    $CXX $COMMON $X -c $f -o "$D/obj/$n.o"
  done
  CC=${CXX%++}
  for f in espeak/src/*.c espeak/english.c; do
    $CC -std=gnu11 -Os -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections -fstack-protector-strong -D_FORTIFY_SOURCE=2 -w -Iespeak -Iespeak/src $BASE -c $f -o "$D/obj/es_$(basename $f .c).o"
  done
  # a function meant for every phone must not come from a file built for newer ones: those export only their table
  for n in kernels_neon kernels_dotprod kernels_fp16; do
    bad=$($TC/llvm-nm --defined-only -g "$D/obj/$n.o" | grep -v " V \| kernels_" | grep -v "7fneural1[0-9]*kernels" || true)
    [ -z "$bad" ] || { echo "$ABI $n shares code: $bad"; exit 1; }
  done
  $CXX -shared -static-libstdc++ -Wl,--gc-sections,--exclude-libs,ALL,-z,relro,-z,now,-z,max-page-size=16384,--no-undefined -Wl,--version-script=$OUT/exports.map,-soname,libfasih_neural.so \
    $COMMON $BASE jni/neural_jni.cpp "$D"/obj/*.o "$LIB" -o "$D/libfasih_neural.so"
  $CXX $COMMON $BASE -static tools/fnsay.cpp "$D"/obj/*.o "$LIB" -o "$D/fnsay"
  [ -z "${TOOLS:-}" ] || for t in $TOOLS; do $CXX $COMMON $BASE -fno-emulated-tls -static $t "$D"/obj/*.o "$LIB" -o "$D/$(basename $t .cpp)"; done
  $TC/llvm-strip --strip-unneeded "$D/libfasih_neural.so" "$D/fnsay"
  ls -l "$D/libfasih_neural.so"
done
