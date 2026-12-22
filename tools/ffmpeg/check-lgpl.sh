#!/usr/bin/env bash
# Checks finished FFmpeg programs before they may be bundled:
#   - LGPL only: no GPL / non-free / version3 build, no GPL-only parts (x264, x265, xvid, fdk-aac, postproc)
#   - only the file and pipe protocols (FFmpeg cannot reach the network)
#   - the encoders/decoders/filters the app relies on are present
#   - the programs only depend on operating-system libraries
#
#   tools/ffmpeg/check-lgpl.sh <bin-dir> <windows-x64|linux-x64|macos-arm64>
set -euo pipefail
BIN="${1:?bin dir}"; PLATFORM="${2:?platform}"
EXE=; [ "$PLATFORM" = windows-x64 ] && EXE=.exe
FF="$BIN/ffmpeg$EXE"; FP="$BIN/ffprobe$EXE"
fail=0
bad() { echo "FAIL: $*" >&2; fail=1; }
ok()  { echo "ok:   $*"; }

for p in "$FF" "$FP"; do
  [ -x "$p" ] || { bad "missing $p"; continue; }
  lic="$("$p" -hide_banner -L 2>&1 | tr -s ' \r\n\t' ' ')"  # one line: FFmpeg wraps the text
  if grep -q 'GNU Lesser General Public' <<<"$lic" && ! grep -qE 'terms of the GNU General Public License' <<<"$lic"; then
    ok "$(basename "$p") licence text is LGPL"
  else bad "$(basename "$p") is not an LGPL build"; fi
  ver="$("$p" -hide_banner -version 2>&1)"
  grep -q 'libpostproc' <<<"$ver" && bad "$(basename "$p") contains libpostproc (GPL)"
done

conf="$("$FF" -hide_banner -buildconf 2>&1)"
for f in --enable-gpl --enable-nonfree --enable-version3 --enable-libx264 --enable-libx265 --enable-libxvid --enable-libfdk-aac --enable-postproc --enable-network; do
  grep -qe "$f" <<<"$conf" && bad "configure contains $f"
done
[ "$fail" -eq 0 ] && ok "configure line has no GPL / non-free / network options"

encoders="$("$FF" -hide_banner -encoders 2>&1)"
decoders="$("$FF" -hide_banner -decoders 2>&1)"
filters="$("$FF" -hide_banner -filters 2>&1)"
for e in libx264 libx265 libxvid libfdk_aac; do
  grep -qE "^ [A-Z.]{6} $e " <<<"$encoders" && bad "forbidden encoder $e present"
done

need() { # need <list> <name> <what>
  if grep -qE "^ [A-Z.]{6} $2 " <<<"$1"; then ok "$3 $2"; else bad "$3 $2 missing"; fi
}
for e in aac libopus libmp3lame libvpx libvpx-vp9 flac pcm_s16le vorbis png mjpeg; do need "$encoders" "$e" encoder; done
for d in h264 hevc vp9 libdav1d aac mp3 opus flac png mjpeg prores; do need "$decoders" "$d" decoder; done
case "$PLATFORM" in
  windows-x64) for e in h264_mf h264_nvenc hevc_nvenc; do need "$encoders" "$e" encoder; done ;;
  linux-x64)   for e in h264_nvenc hevc_nvenc; do need "$encoders" "$e" encoder; done ;;
  macos-arm64) for e in h264_videotoolbox hevc_videotoolbox; do need "$encoders" "$e" encoder; done ;;
esac
for f in xfade overlay amix afade scale trim atrim setpts concat acrossfade movie amovie tpad premultiply transpose hflip vflip adelay apad loop fade anullsrc aformat loudnorm pan volume anull; do
  if grep -qE "^ [A-Z.]{2,3} +$f " <<<"$filters"; then ok "filter $f"; else bad "filter $f missing"; fi
done
muxers="$("$FF" -hide_banner -muxers 2>&1)"
for m in mp3 ipod ogg opus wav flac s16le mp4 webm; do
  if grep -qE "^ +[DE.]{1,2} +$m " <<<"$muxers"; then ok "muxer $m"; else bad "muxer $m missing"; fi
done

# Only file: and pipe: may be readable/writable.
protos="$("$FF" -hide_banner -protocols 2>&1 | tr -d '\r' | sed 's/^ *//' | grep -vE '^(Supported file protocols:|Input:|Output:)$|^$' | LC_ALL=C sort -u | tr '\n' ' ')"
if [ "$protos" = "file pipe " ]; then ok "protocols: $protos"; else bad "unexpected protocols: $protos"; fi

# Runtime dependencies: operating-system libraries only.
case "$PLATFORM" in
  windows-x64)
    if ! command -v objdump >/dev/null; then
      bad "objdump not found: run this check from the MSYS2 UCRT64 shell"
    else
      for p in "$FF" "$FP"; do
        deps="$(objdump -p "$p" | awk '/DLL Name:/ {print tolower($3)}' | sort -u)"
        for d in $deps; do
          case "$d" in
            kernel32.dll|user32.dll|advapi32.dll|bcrypt.dll|ole32.dll|oleaut32.dll|shell32.dll|shlwapi.dll|gdi32.dll|ws2_32.dll|secur32.dll|mfplat.dll|mfuuid.dll|strmiids.dll|psapi.dll|api-ms-win-*.dll|ucrtbase.dll|msvcrt.dll|d3d11.dll|dxgi.dll|mf.dll|propsys.dll|crypt32.dll|ntdll.dll) ;;
            *) bad "$(basename "$p") needs non-system DLL $d" ;;
          esac
        done
      done
      ok "DLL dependencies checked"
    fi ;;
  linux-x64)
    for p in "$FF" "$FP"; do
      for d in $(ldd "$p" | awk '{print $1}'); do
        case "$d" in linux-vdso.so.1|/lib64/ld-linux-x86-64.so.2|libc.so.6|libm.so.6|libdl.so.2|libpthread.so.0|librt.so.1|libgcc_s.so.1) ;;
          *) bad "$(basename "$p") needs $d" ;;
        esac
      done
    done
    ok "shared-library dependencies checked" ;;
  macos-arm64)
    for p in "$FF" "$FP"; do
      otool -L "$p" | tail -n +2 | awk '{print $1}' | while read -r d; do
        case "$d" in /usr/lib/*|/System/Library/*) ;; *) echo "FAIL: $(basename "$p") needs $d" >&2; exit 1 ;; esac
      done || fail=1
    done
    ok "dylib dependencies checked" ;;
esac

if [ "$fail" -ne 0 ]; then echo "FFmpeg checks FAILED" >&2; exit 1; fi
echo "All FFmpeg checks passed."
