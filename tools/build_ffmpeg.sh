#!/usr/bin/env bash
# FFmpeg for Android arm64 (static), only what FF9's movies need: Ogg demuxer, Theora (vp3.c)
# and Vorbis decoders, swscale. FF9's movies (StreamingAssets/ma/*.bytes) are Ogg Theora; the
# game's theorawrapper.dll is replaced by src/host/theora.c on top of these.
# Source: FF7Recomp's FFmpeg checkout (n9.0.2). Output: out/ffmpeg/{include,lib}.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="${FFMPEG_SRC:-$ROOT/dl/ffmpeg}"
OUT="$ROOT/out/ffmpeg"
SDK="${ANDROID_SDK:-/opt/android-sdk}"
NDK="$(ls -d "$SDK/ndk/"* | tail -n1)"
HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64"
TC="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
MAKE="${MAKE:-make}"
HOST_CC="${HOST_CC:-clang}"
API=29
mkdir -p "$OUT/build" "$OUT/tmp"
export TMPDIR="$OUT/tmp" TMP="$OUT/tmp" TEMP="$OUT/tmp"
printf '#!/bin/sh\nexec "%s" "$@"\n' "$HOST_CC" > "$OUT/hostcc.sh"
chmod +x "$OUT/hostcc.sh"
# keep this PC's folder names out of the binaries (they end up in the APK)
PREFIX_MAP="-ffile-prefix-map=$SRC=ffmpeg -ffile-prefix-map=$OUT=build"
cd "$OUT/build"
"$SRC/configure" \
  --prefix="$OUT" \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$TC/aarch64-linux-android$API-clang" \
  --cxx="$TC/aarch64-linux-android$API-clang++" \
  --ar="$TC/llvm-ar" --nm="$TC/llvm-nm" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" \
  --pkg-config=false --host-cc="$OUT/hostcc.sh" \
  --enable-static --disable-shared --enable-pic \
  --disable-programs --disable-doc --disable-debug --disable-avdevice --disable-avfilter \
  --disable-everything \
  --enable-avcodec --enable-avformat --enable-avutil --enable-swscale --enable-swresample \
  --enable-protocol=file \
  --enable-demuxer=ogg \
  --enable-decoder=theora,vp3,vorbis \
  --enable-parser=vp3,vorbis \
  --enable-neon --disable-vulkan --disable-mediacodec --disable-jni \
  --extra-cflags="-O2 -fPIC $PREFIX_MAP" > "$OUT/configure.log" 2>&1 || { tail -30 "$OUT/configure.log"; exit 1; }
sed -i 's|/\([a-z]\)/Users/|\U\1\E:/Users/|g' Makefile ffbuild/config.mak
sed -i 's|^#define FFMPEG_CONFIGURATION .*|#define FFMPEG_CONFIGURATION "FF9Recomp tools/build_ffmpeg.sh"|' config.h
echo "configured; building"
"$MAKE" -j"${BUILD_JOBS:-2}" > "$OUT/make.log" 2>&1 || { tail -30 "$OUT/make.log"; exit 1; }
"$MAKE" install > "$OUT/install.log" 2>&1 || true
for l in libavcodec libavformat libavutil libswresample libswscale; do
  mkdir -p "$OUT/include/$l"; cp "$SRC/$l"/*.h "$OUT/include/$l/"
done
cp libavutil/avconfig.h libavutil/ffversion.h "$OUT/include/libavutil/"
ls -la "$OUT/lib"
