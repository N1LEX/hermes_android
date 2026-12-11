#!/usr/bin/env bash
# Record the keyboard opening on the emulator and dump frames: tools/kb-record.sh <outdir> [tap_x tap_y]
set -euo pipefail
A=${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb
FF=$(command -v ffmpeg || echo /root/.hermes/tools/ffmpeg-9.0.1-linux-x64/bin/ffmpeg)
OUT=${1:?outdir}; X=${2:-400}; Y=${3:-2096}
mkdir -p "$OUT"; rm -f "$OUT"/*.png
sleep 0.5
$A shell screenrecord --time-limit 6 --bit-rate 8000000 /sdcard/kb.mp4 &
REC=$!
sleep 0.7
$A shell input tap "$X" "$Y"
wait $REC || true
$A pull /sdcard/kb.mp4 "$OUT/kb.mp4" >/dev/null
"$FF" -loglevel error -i "$OUT/kb.mp4" -vf "fps=20,scale=216:-1,tile=12x10" -frames:v 1 "$OUT/sheet.png"
echo "$OUT/sheet.png"
