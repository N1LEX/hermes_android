#!/usr/bin/env bash
# Install the debug APK on the running emulator, start it, inject a debug Webapp session over CDP.
# Requires tools/debug-session.sh mint first. Prints the forwarded CDP port (9333).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
A=${ANDROID_HOME:-/opt/android-sdk}/platform-tools/adb
PKG=io.n1lex.hermes.debug
SITE=$(grep -o "/[^ ]*site-packages" /proc/$(pgrep -f 'hermes.*gateway run' | head -1)/maps | sort -u | head -1)
PY=${SITE%/lib/*}/bin/python
for i in $(seq 90); do [ "$($A shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 5; done
$A install -r "$ROOT/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
$A shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
$A shell am force-stop $PKG
$A shell am start -n $PKG/io.n1lex.hermes.MainActivity >/dev/null
for i in $(seq 30); do P=$($A shell pidof $PKG | tr -d "\r" || true); [ -n "$P" ] && { $A shell cat /proc/net/unix | grep -q "webview_devtools_remote_$P" && break; }; sleep 2; done
$A forward tcp:9333 localabstract:webview_devtools_remote_$P >/dev/null
"$PY" "$ROOT/tools/cdp_probe.py" 9333 "${WAIT:-20}" | grep -E 'EXC|STATE' | cut -c1-240
