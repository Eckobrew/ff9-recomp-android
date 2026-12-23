#!/bin/bash
# SoLoud (zlib licence) for Android arm64, with its C API: Memoria's SoLoud audio backend P/Invokes
# soloud.dll (Soloud_*, Bus_*, Queue_*, WavStream_*). Sources: FF7Recomp's copy of FFNx's SoLoud fork.
# Output: out/soloud/libsoloud.a (linked into the host, which exports the C API).
set -e
cd "$(dirname "$0")/.."
SDK=${ANDROID_SDK:-/opt/android-sdk}
NDK=$(ls -d "$SDK/ndk/"* | tail -n1)
HOST_TAG=$(uname -s | tr '[:upper:]' '[:lower:]')-x86_64
BIN=$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin
SRC=${SOLOUD_SRC:-dl/soloud}
OUT=out/soloud
mkdir -p $OUT/obj
# a patched copy of the sources (patches/soloud-*.sh)
SL=$OUT/src-copy
if [ ! -f $SL/.patched ]; then
  rm -rf $SL && mkdir -p $SL && cp -r $SRC/include $SRC/src $SL/
  bash patches/soloud-memory-ogg.sh $SL/src/audiosource/wav/soloud_wavstream.cpp
  bash patches/soloud-loop-end.sh $SL
  touch $SL/.patched
fi
if [ ! -f $SL/.patched-buffer ]; then
  bash patches/soloud-android-buffer.sh $SL
  touch $SL/.patched-buffer
fi
srcs=$(ls $SL/src/core/*.cpp $SL/src/audiosource/wav/*.cpp $SL/src/audiosource/wav/*.c $SL/src/filter/*.cpp \
          $SL/src/backend/miniaudio/*.cpp $SL/src/c_api/soloud_c.cpp \
          $SL/src/audiosource/{ay,monotone,noise,sfxr,speech,tedsid,vic,vizsn}/*.cpp $SL/src/audiosource/openmpt/*.c* 2>/dev/null)
objs=""
pids=""
active=0
for s in $srcs; do
  o=$OUT/obj/$(echo "$s" | sed 's#.*/src/##; s#[/.]#_#g').o
  objs="$objs $o"
  [ -f "$o" ] && [ "$o" -nt "$s" ] && continue
  case "$s" in *.c) cc="$BIN/clang";; *) cc="$BIN/clang++ -std=c++17";; esac
  $cc --target=aarch64-linux-android29 -O2 -fPIC -w -DWITH_MINIAUDIO -I$SL/include -I$SL/src/backend/miniaudio -c "$s" -o "$o" &
  pids="$pids $!"
  active=$((active + 1))
  if [ "$active" -ge "${BUILD_JOBS:-2}" ]; then
    for p in $pids; do wait "$p"; done
    pids=""; active=0
  fi
done
for p in $pids; do wait $p; done
rm -f $OUT/libsoloud.a
$BIN/llvm-ar rcs $OUT/libsoloud.a $objs
echo "$OUT/libsoloud.a: $(echo $objs | wc -w) objects"
