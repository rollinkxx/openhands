#!/usr/bin/env bash
# Runs the real-site load diagnostic on the emulator booted by
# reactivecircus/android-emulator-runner. The action executes `script:` with `sh -c` per line,
# so all logic lives here.
#
#   run-real-site-diag.sh <version-label> <api-level>
#
# Writes one instrument transcript and one logcat dump per scenario into diag-out/.
set -uo pipefail

VERSION=${1:-unknown}
API=${2:-unknown}
OUT=diag-out
APP_APK=app/build/outputs/apk/debug/app-debug.apk
TEST_APK=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
RUNNER=dev.openhands.mobile.test/androidx.test.runner.AndroidJUnitRunner
PKG=dev.openhands.mobile

log() { printf '==> %s\n' "$*"; }

mkdir -p "$OUT"

log "waiting for device"
adb wait-for-device
for _ in $(seq 1 120); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
    sleep 2
done
log "boot_completed=$(adb shell getprop sys.boot_completed | tr -d '\r')"

adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell settings put global animator_duration_scale 0 || true
adb shell input keyevent 82 || true
adb shell wm dismiss-keyguard || true
adb shell svc power stayon true || true

log "installing app and test APKs"
adb install -r -t "$APP_APK" || log "WARNING: app install failed"
adb install -r -t "$TEST_APK" || log "WARNING: test install failed"
adb shell pm list packages | grep -q "$PKG" || log "WARNING: $PKG not installed"

pull_screenshots() {
    local prefix=$1
    local dir="$OUT/${prefix}-screenshots"
    mkdir -p "$dir"
    for shot in $(adb shell run-as "$PKG" ls files/screenshots 2>/dev/null | tr -d '\r'); do
        adb exec-out run-as "$PKG" cat "files/screenshots/$shot" > "$dir/$shot" 2>/dev/null || true
    done
    ls -l "$dir" 2>/dev/null || true
}

run_scenario() {
    local name=$1
    local method=$2
    local prefix="${VERSION}-api${API}-${name}"
    log "scenario $name ($method)"
    # Cold cache every time: the single page app must fetch its route module from the network,
    # which is the window the pause can break. Without this, an earlier scenario warms the cache
    # and hides the race.
    adb shell pm clear "$PKG" >/dev/null 2>&1 || true
    adb logcat -c || true
    adb shell am instrument -w -e screenshots true \
        -e class "dev.openhands.mobile.RealSiteLoadDiagTest#$method" \
        "$RUNNER" > "$OUT/${prefix}-instrument.txt" 2>&1
    adb logcat -d -s OpenHandsWebDiag:V chromium:V > "$OUT/${prefix}-logcat.txt" 2>&1 || true
    adb logcat -d > "$OUT/${prefix}-logcat-full.txt" 2>&1 || true
    pull_screenshots "$prefix"
    grep -h "DIAG_RESULT" "$OUT/${prefix}-logcat.txt" >> "$OUT/summary.txt" 2>/dev/null || true
    log "scenario $name done"
}

run_scenario scenario1 scenario1_coldLoadRealSite
run_scenario scenario2 scenario2_backgroundWhileLoading
run_scenario scenario3 scenario3_pauseTimersOnly
run_scenario scenario4 scenario4_webViewOnPauseOnly
run_scenario scenario5 scenario5_backgroundDuringSplash

log "summary"
cat "$OUT/summary.txt" 2>/dev/null || log "no DIAG_RESULT lines captured"
