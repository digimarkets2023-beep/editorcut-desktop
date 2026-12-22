#!/usr/bin/env bash
# Builds the FFmpeg bundled with EditorCut Desktop: LGPL-2.1-or-later only, no GPL, no non-free parts.
#
#   tools/ffmpeg/build.sh <output-dir> [download-cache-dir]
#
# Runs on: Windows (MSYS2 UCRT64 shell), Linux x64 (Ubuntu 22.04 or newer), macOS arm64.
# Needs: a C compiler, make, perl, nasm, meson, ninja, pkg-config, curl, tar, xz, sha256sum/shasum.
#
# Output:
#   <out>/bin/ffmpeg[.exe], <out>/bin/ffprobe[.exe]   the programs the app ships
#   <out>/bin/licenses/                               licence texts of everything inside them
#   <out>/bin/BUILDINFO.txt                           versions, hashes, exact configure line
#   <out>/sources/                                    the exact source archives (LGPL "corresponding source")
#
# The FFmpeg feature set is deliberately small: only the "file" and "pipe" protocols (FFmpeg cannot
# open network addresses), no capture devices, no ffplay. See docs/FFMPEG.md.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="${1:?usage: build.sh <output-dir> [download-cache-dir]}"
CACHE="${2:-$OUT/downloads}"
mkdir -p "$OUT" "$CACHE"
OUT="$(cd "$OUT" && pwd)"
CACHE="$(cd "$CACHE" && pwd)"
WORK="$OUT/work"
PREFIX="$OUT/prefix"
BIN="$OUT/bin"
rm -rf "$WORK" "$PREFIX" "$BIN" "$OUT/sources"
mkdir -p "$WORK" "$PREFIX/lib" "$PREFIX/include" "$BIN/licenses" "$OUT/sources"

case "$(uname -s)" in
  MINGW*|MSYS*) PLATFORM=windows-x64; EXE=.exe ;;
  Linux)        PLATFORM=linux-x64;   EXE= ;;
  Darwin)       PLATFORM=macos-arm64; EXE= ;;
  *) echo "Unsupported system: $(uname -s)" >&2; exit 1 ;;
esac
if [ "$PLATFORM" = windows-x64 ] && [ "${MSYSTEM:-}" != UCRT64 ]; then
  echo "On Windows run this from the MSYS2 UCRT64 shell (MSYSTEM=UCRT64)." >&2; exit 1
fi
if [ "$PLATFORM" = macos-arm64 ] && [ "$(uname -m)" != arm64 ]; then
  echo "macOS builds must run on Apple Silicon." >&2; exit 1
fi

JOBS="$(getconf _NPROCESSORS_ONLN 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo 4)"
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export CFLAGS="-O2 -I$PREFIX/include"
export LDFLAGS="-L$PREFIX/lib"
if [ "$PLATFORM" = macos-arm64 ]; then
  export MACOSX_DEPLOYMENT_TARGET=12.0
fi

sha256_of() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

# --- Download + verify every source archive -------------------------------------------------------
# (No bash associative arrays: macOS ships bash 3.2.)
NAMES="$(awk '!/^#/ && NF==4 {print $1}' "$HERE/sources.lock")"
field() { awk -v n="$1" -v c="$2" '!/^#/ && $1==n {print $c}' "$HERE/sources.lock"; }
version_of() { field "$1" 2; }
sha_of()     { field "$1" 3; }
url_of()     { field "$1" 4; }
file_of()    { local u; u="$(url_of "$1")"; echo "$1-$(version_of "$1").tar.${u##*.tar.}"; }

fetch() {
  local name=$1 f want got
  f="$CACHE/$(file_of "$name")"; want="$(sha_of "$name")"
  if [ ! -f "$f" ] || [ "$(sha256_of "$f")" != "$want" ]; then
    echo "Downloading $name $(version_of "$name")"
    curl -fL --retry 3 --proto '=https' --tlsv1.2 -o "$f.part" "$(url_of "$name")"
    mv "$f.part" "$f"
  fi
  got="$(sha256_of "$f")"
  if [ "$got" != "$want" ]; then
    echo "SHA-256 mismatch for $name: expected $want, got $got" >&2; rm -f "$f"; exit 1
  fi
  cp "$f" "$OUT/sources/"
  mkdir -p "$WORK/$name"
  tar -xf "$f" -C "$WORK/$name" --strip-components=1
}
for n in $NAMES; do fetch "$n"; done

lic() { cp "$WORK/$1/$2" "$BIN/licenses/$1-$(basename "$2")"; }

# --- zlib (Zlib licence): compiled directly, the same way on every OS -----------------------------
# (zlib's own configure would find unistd.h; without it lseek/read/write are undeclared.)
( cd "$WORK/zlib"
  unistd=-DHAVE_UNISTD_H
  [ "$PLATFORM" = windows-x64 ] && unistd=
  for c in adler32 compress crc32 deflate gzclose gzlib gzread gzwrite infback inffast inflate inftrees trees uncompr zutil; do
    cc $CFLAGS $unistd -c "$c.c" -o "$c.o"
  done
  ar rcs "$PREFIX/lib/libz.a" ./*.o
  cp zlib.h zconf.h "$PREFIX/include/" )
sed -n '/^Copyright notice:/,$p' "$WORK/zlib/README" > "$BIN/licenses/zlib-LICENSE.txt"

# --- libvpx (BSD-3-Clause + patent grant): VP8/VP9 for WebM ---------------------------------------
( cd "$WORK/libvpx"
  target=()  # used as ${target[@]+...} below: bash 3.2 (macOS) calls an empty list "unbound"
  [ "$PLATFORM" = windows-x64 ] && target=(--target=x86_64-win64-gcc)
  ./configure --prefix="$PREFIX" ${target[@]+"${target[@]}"} --disable-shared --enable-static --enable-pic \
    --disable-examples --disable-tools --disable-docs --disable-unit-tests --enable-vp9-highbitdepth
  make -j"$JOBS" && make install )
lic libvpx LICENSE; lic libvpx PATENTS

# --- Opus (BSD-3-Clause) --------------------------------------------------------------------------
( cd "$WORK/opus"
  ./configure --prefix="$PREFIX" --disable-shared --enable-static --with-pic --disable-doc \
    --disable-extra-programs --disable-stack-protector
  make -j"$JOBS" && make install )
lic opus COPYING

# --- LAME (LGPL-2.0-or-later): MP3 encoding -------------------------------------------------------
( cd "$WORK/lame"
  ./configure --prefix="$PREFIX" --disable-shared --enable-static --with-pic --disable-frontend \
    --disable-gtktest --disable-decoder
  make -j"$JOBS" && make install )
lic lame COPYING

# --- dav1d (BSD-2-Clause): AV1 decoding -----------------------------------------------------------
( cd "$WORK/dav1d"
  meson setup build --prefix="$PREFIX" --libdir=lib --buildtype=release --default-library=static \
    -Denable_tools=false -Denable_tests=false -Denable_examples=false
  ninja -C build && ninja -C build install )
lic dav1d COPYING

# --- NVIDIA codec headers (MIT, headers only; the driver is loaded at run time if present) ---------
if [ "$PLATFORM" != macos-arm64 ]; then
  ( cd "$WORK/nv-codec-headers" && make PREFIX="$PREFIX" install )
  sed -n '1,/\*\//p' "$WORK/nv-codec-headers/include/ffnvcodec/nvEncodeAPI.h" > "$BIN/licenses/nv-codec-headers-LICENSE.txt"
fi

# --- FFmpeg (LGPL-2.1-or-later) -------------------------------------------------------------------
platform_flags=()
case "$PLATFORM" in
  windows-x64) platform_flags=(--enable-mediafoundation --enable-d3d11va --enable-dxva2
                               --enable-ffnvcodec --enable-nvenc --enable-nvdec --enable-cuvid
                               --extra-ldflags=-static) ;;
  linux-x64)   platform_flags=(--enable-ffnvcodec --enable-nvenc --enable-nvdec --enable-cuvid) ;;
  macos-arm64) platform_flags=(--enable-videotoolbox --enable-audiotoolbox) ;;
esac

# Guard: the configure line must never turn on GPL or non-free code.
FF_FLAGS=(
  --prefix="$PREFIX" --pkg-config-flags=--static
  --extra-cflags="-I$PREFIX/include" --extra-ldflags="-L$PREFIX/lib"
  --disable-debug --disable-doc --disable-ffplay --disable-shared --enable-static
  --disable-autodetect --disable-network --disable-devices
  --disable-protocols --enable-protocol=file --enable-protocol=pipe
  --enable-zlib --enable-libvpx --enable-libopus --enable-libmp3lame --enable-libdav1d
  "${platform_flags[@]}"
)
for f in "${FF_FLAGS[@]}"; do
  case "$f" in --enable-gpl|--enable-nonfree|--enable-version3|--enable-libx264|--enable-libx265|--enable-libxvid|--enable-libfdk-aac|--enable-postproc)
    echo "Forbidden FFmpeg option: $f" >&2; exit 1 ;;
  esac
done

( cd "$WORK/ffmpeg"
  ./configure "${FF_FLAGS[@]}" | tee "$OUT/configure.log"
  grep -q '^License: LGPL version 2.1 or later' "$OUT/configure.log" || { echo "FFmpeg configure is not LGPL-2.1+" >&2; exit 1; }
  make -j"$JOBS" && make install )
cp "$PREFIX/bin/ffmpeg$EXE" "$PREFIX/bin/ffprobe$EXE" "$BIN/"
strip "$BIN/ffmpeg$EXE" "$BIN/ffprobe$EXE" 2>/dev/null || strip -x "$BIN/ffmpeg$EXE" "$BIN/ffprobe$EXE"
lic ffmpeg COPYING.LGPLv2.1; lic ffmpeg LICENSE.md
if [ "$PLATFORM" = windows-x64 ]; then
  # -static puts the MinGW-w64 runtime, winpthreads and libgcc inside the .exe: ship their notices.
  L="${MINGW_PREFIX:-/ucrt64}/share/licenses"
  for f in crt/COPYING.MinGW-w64-runtime.txt crt/COPYING.MinGW-w64.txt winpthreads/COPYING libgcc/COPYING.RUNTIME; do
    [ -f "$L/$f" ] || { echo "Missing runtime licence $L/$f" >&2; exit 1; }
    cp "$L/$f" "$BIN/licenses/mingw-$(echo "$f" | tr / -)"
  done
fi

# --- Build record ---------------------------------------------------------------------------------
{
  echo "EditorCut Desktop - bundled FFmpeg"
  echo "Platform: $PLATFORM"
  echo "Licence: LGPL-2.1-or-later (no GPL, no non-free components)"
  echo "Built: $(date -u +%Y-%m-%dT%H:%MZ)"
  echo
  echo "Sources (also in the 'sources' folder of the build and on the project's release page):"
  for n in $NAMES; do
    echo "  $n $(version_of "$n")  sha256=$(sha_of "$n")  $(url_of "$n")"
  done
  echo
  echo "Build script: tools/ffmpeg/build.sh in the EditorCut Desktop repository"
  echo "FFmpeg configure line:"
  "$BIN/ffmpeg$EXE" -hide_banner -buildconf | sed 's/^/  /'
  echo
  echo "Program hashes:"
  echo "  ffmpeg$EXE  sha256=$(sha256_of "$BIN/ffmpeg$EXE")"
  echo "  ffprobe$EXE sha256=$(sha256_of "$BIN/ffprobe$EXE")"
} > "$BIN/BUILDINFO.txt"

"$HERE/check-lgpl.sh" "$BIN" "$PLATFORM"
echo "Done: $BIN"
