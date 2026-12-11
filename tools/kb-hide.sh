#!/usr/bin/env bash
# Record the keyboard closing (BACK) and save a strip of frames: tools/kb-hide.sh <outdir>
set -euo pipefail
A=${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb
FF=$(command -v ffmpeg || echo /root/.hermes/tools/ffmpeg-9.0.1-linux-x64/bin/ffmpeg)
OUT=${1:?outdir}; mkdir -p "$OUT"; rm -f "$OUT"/h_*.png
$A shell screenrecord --time-limit 10 /sdcard/kh.mp4 &
REC=$!
sleep 0.7
$A shell input keyevent 4
wait $REC || true
$A pull /sdcard/kh.mp4 "$OUT/kh.mp4" >/dev/null
for t in 0.5 1.0 1.5 2.0 2.5 3.0 3.5 4.5; do
  "$FF" -loglevel error -y -ss $t -i "$OUT/kh.mp4" -frames:v 1 -vf "crop=1080:1400:0:1000,scale=270:-1" "$OUT/h_$t.png" || true
done
"$FF" -loglevel error -y -pattern_type glob -i "$OUT/h_*.png" -vf tile=8x1 -frames:v 1 "$OUT/hstrip.png"
echo "$OUT/hstrip.png"
