#!/usr/bin/env bash
# Launches the signed release APK against the real site and records what the WebView reports.
# The release build is what the owner installs, and R8 changes it, so it is measured separately
# from the debug instrumentation runs.
set -uo pipefail

OUT=diag-out
APK=app/build/outputs/apk/release/app-release.apk
PKG=dev.openhands.mobile
log() { printf '==> %s\n' "$*"; }

mkdir -p "$OUT"
log "waiting for device"
adb wait-for-device
for _ in $(seq 1 120); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
done
adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell settings put global animator_duration_scale 0 || true
adb shell input keyevent 82 || true
adb shell wm dismiss-keyguard || true
adb shell svc power stayon true || true

log "installing release APK"
adb install -r "$APK" || log "WARNING: release install failed"
adb shell pm clear "$PKG" >/dev/null 2>&1 || true

log "cold launch"
adb logcat -c || true
adb shell am start -W -n "$PKG/.MainActivity" > "$OUT/release-am-start.txt" 2>&1 || true
sleep 30
adb logcat -d -s OpenHandsWebDiag:V chromium:V > "$OUT/release-logcat.txt" 2>&1 || true
adb logcat -d > "$OUT/release-logcat-full.txt" 2>&1 || true
adb exec-out screencap -p > "$OUT/release-screen.png" 2>/dev/null || true
grep -h "stage=finished\|stage=commit\|DIAG" "$OUT/release-logcat.txt" >> "$OUT/summary.txt" 2>/dev/null || true
log "release cold start done"
cat "$OUT/summary.txt" 2>/dev/null || true
