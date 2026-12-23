#!/bin/bash
# Everything the Mac app brings along, for the CPU this runs on (arm64 or x86_64):
#   <out>/Frameworks  libmpv + libraries (from the IINA release), libResonaNowPlaying.dylib
#   <out>/tools       yt-dlp, deno (yt-dlp needs a JavaScript runtime for YouTube), ffmpeg, ffprobe, whisper-cli
# Usage: fetch-deps.sh <out dir> <folder for the compiled tools, reused if it is filled>
set -eo pipefail # no -u: empty arrays are "unbound" in the bash 3.2 of macOS
OUT="$1"
BUILT="$2"
ARCH="$(uname -m)"
REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
export MACOSX_DEPLOYMENT_TARGET=12.0
JOBS="$(sysctl -n hw.ncpu)"

IINA_VERSION=1.5.2
IINA_SHA256=59f72c0ce3d70f929ced4e4343124705db55fb2aa1acf46d7c8dd1e5b7134b17
FFMPEG_VERSION=8.1
FFMPEG_SHA256=b072aed6871998cce9b36e7774033105ca29e33632be5b6347f3206898e0756a

WORK="$(mktemp -d)"
rm -rf "$OUT"
mkdir -p "$OUT/Frameworks" "$OUT/tools" "$BUILT"
get() { curl -fsSL --retry 5 --retry-all-errors -o "$2" "$1"; }

echo "== libmpv (IINA $IINA_VERSION, GPLv3)"
get "https://github.com/iina/iina/releases/download/v$IINA_VERSION/IINA.v$IINA_VERSION.dmg" "$WORK/iina.dmg"
echo "$IINA_SHA256  $WORK/iina.dmg" | shasum -a 256 -c -
hdiutil attach -quiet -nobrowse -readonly -mountpoint "$WORK/iina" "$WORK/iina.dmg"
SRC="$WORK/iina/IINA.app/Contents/Frameworks"
# libmpv and, recursively, what it links to; only this CPU's half.
queue=(libmpv.2.dylib)
while [ ${#queue[@]} -gt 0 ]; do
  lib="${queue[0]}"
  queue=("${queue[@]:1}")
  [ -e "$OUT/Frameworks/$lib" ] && continue
  if lipo -info "$SRC/$lib" | grep -q "Non-fat"; then cp -L "$SRC/$lib" "$OUT/Frameworks/$lib"; else lipo "$SRC/$lib" -thin "$ARCH" -output "$OUT/Frameworks/$lib"; fi
  chmod u+w "$OUT/Frameworks/$lib"
  while read -r dep; do queue+=("$dep"); done < <(otool -L "$OUT/Frameworks/$lib" | awk '/@rpath|@loader_path|@executable_path/ {print $1}' | xargs -n1 basename | sort -u)
done
hdiutil detach -quiet "$WORK/iina" || true
install_name_tool -add_rpath @loader_path "$OUT/Frameworks/libmpv.2.dylib"

echo "== Now Playing bridge"
clang -dynamiclib -fobjc-arc -O2 -Wall -Werror -framework AppKit -framework MediaPlayer \
  -install_name @rpath/libResonaNowPlaying.dylib -o "$OUT/Frameworks/libResonaNowPlaying.dylib" "$REPO/desktop/native/macos/ResonaNowPlaying.m"

echo "== yt-dlp (always the newest: old ones stop working with YouTube)"
get https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_macos.zip "$WORK/yt-dlp_macos.zip"
get https://github.com/yt-dlp/yt-dlp/releases/latest/download/SHA2-256SUMS "$WORK/sums"
(cd "$WORK" && grep ' yt-dlp_macos.zip$' sums | shasum -a 256 -c -)
ditto -x -k "$WORK/yt-dlp_macos.zip" "$OUT/tools"
mv "$OUT/tools/yt-dlp_macos" "$OUT/tools/yt-dlp"

echo "== deno"
DENO="deno-$([ "$ARCH" = arm64 ] && echo aarch64 || echo x86_64)-apple-darwin.zip"
get "https://github.com/denoland/deno/releases/latest/download/$DENO" "$WORK/$DENO"
ditto -x -k "$WORK/$DENO" "$OUT/tools"

if [ ! -x "$BUILT/ffmpeg" ] || [ ! -x "$BUILT/ffprobe" ]; then
echo "== ffmpeg $FFMPEG_VERSION (LGPL, only what macOS itself provides)"
get "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" "$WORK/ffmpeg.tar.xz"
echo "$FFMPEG_SHA256  $WORK/ffmpeg.tar.xz" | shasum -a 256 -c -
tar -C "$WORK" -xJf "$WORK/ffmpeg.tar.xz"
(
  cd "$WORK/ffmpeg-$FFMPEG_VERSION"
  # shellcheck disable=SC2046
  ./configure --disable-autodetect --enable-securetransport --enable-zlib --enable-audiotoolbox --disable-doc \
    --disable-ffplay --disable-debug $([ "$ARCH" = x86_64 ] && echo --disable-x86asm) > configure.log || { tail -20 configure.log ffbuild/config.log; exit 1; }
  make -j"$JOBS" ffmpeg ffprobe > make.log 2>&1 || { tail -30 make.log; exit 1; }
  cp ffmpeg ffprobe "$BUILT/"
)
fi

if [ ! -x "$BUILT/whisper-cli" ]; then
echo "== whisper.cpp (AI lyrics sync)"
cmake -S "$REPO/native/whisper.cpp" -B "$WORK/whisper" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF \
  -DGGML_METAL=OFF -DGGML_OPENMP=OFF -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_SERVER=OFF > "$WORK/whisper.log"
cmake --build "$WORK/whisper" --target whisper-cli -j"$JOBS" >> "$WORK/whisper.log" 2>&1 || { tail -30 "$WORK/whisper.log"; exit 1; }
cp "$WORK/whisper/bin/whisper-cli" "$BUILT/"
fi
cp "$BUILT"/{ffmpeg,ffprobe,whisper-cli} "$OUT/tools/"

rm -rf "$WORK"
du -sh "$OUT/Frameworks" "$OUT/tools"
