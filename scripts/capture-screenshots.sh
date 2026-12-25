#!/usr/bin/env bash
# Captures splash, real-site and offline-panel screenshots on the emulator booted by
# reactivecircus/android-emulator-runner, then measures cold start three times per build.
# Uses `am instrument` directly so the app stays installed while the PNGs are pulled out of
# its private storage.
set -euo pipefail

PKG=dev.openhands.mobile
TEST_PKG=dev.openhands.mobile.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
DEBUG_APK=app/build/outputs/apk/debug/app-debug.apk
TEST_APK=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
RELEASE_APK=app/build/outputs/apk/release/app-release.apk
OUT_DIR=screenshots
COLD_START_RUNS=3

log() { printf '==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

[ -f "$DEBUG_APK" ] || fail "missing $DEBUG_APK (run ./gradlew assembleDebug assembleDebugAndroidTest)"
[ -f "$TEST_APK" ] || fail "missing $TEST_APK"

mkdir -p "$OUT_DIR"
adb wait-for-device

log "installing app and test APKs"
adb install -r "$DEBUG_APK"
adb install -r "$TEST_APK"

adb shell am force-stop "$PKG"
# The runner boots with animations off; the header marquee needs them on to be photographed.
log "enabling animations for the marquee frame"
adb shell settings put global animator_duration_scale 1
log "running ScreenshotTest"
set +e
adb shell am instrument -w \
    -e screenshots true \
    -e class dev.openhands.mobile.ScreenshotTest \
    "$TEST_PKG/$RUNNER" | tee instrument.txt
instrument_rc=${PIPESTATUS[0]}
set -e

# `am instrument` exits 0 even when a test fails, so the verdict is read from its output.
if [ "$instrument_rc" -ne 0 ] || ! tr -d '\r' <instrument.txt | grep -qE '^OK \([0-9]+ tests?\)'; then
    cat instrument.txt
    fail "ScreenshotTest did not report OK (am instrument exit $instrument_rc)"
fi

adb shell settings put global animator_duration_scale 0

for name in splash web offline header-dark header-light header-title header-marquee; do
    if adb shell "run-as $PKG ls files/screenshots/$name.png" >/dev/null 2>&1; then
        adb exec-out "run-as $PKG cat files/screenshots/$name.png" >"$OUT_DIR/$name.png"
        log "pulled $OUT_DIR/$name.png ($(stat -c %s "$OUT_DIR/$name.png") bytes)"
    fi
done
adb shell "run-as $PKG rm -rf files/screenshots" >/dev/null 2>&1 || true

# Independent capture straight from the framebuffer: if the in-process screenshot and this one
# disagree, the difference is in the capture path, not in the page.
capture_web_framebuffer() {
    adb shell am force-stop "$PKG"
    adb shell am start -n "$PKG/.MainActivity" >/dev/null
    sleep 15
    adb exec-out screencap -p >"$OUT_DIR/web-framebuffer.png" || true
    if [ -s "$OUT_DIR/web-framebuffer.png" ]; then
        log "web framebuffer: $(stat -c %s "$OUT_DIR/web-framebuffer.png") bytes"
    else
        log "FINDING: framebuffer capture produced no file"
    fi
}
capture_web_framebuffer

# What the page actually contained, and what the renderer complained about.
adb logcat -d -s OpenHandsWebDiag:V >web-diagnostics.txt || true
adb logcat -d \
    | grep -iE 'chromium|WebViewFactory|cr_|ERR_BLOCKED_BY_|Content Security Policy|net::ERR|renderer' \
    | tail -200 >web-render-log.txt || true
log "web diagnostics:"
cat web-diagnostics.txt

# ScreenshotTest already rejects uniform frames; here only presence and a sane size are checked.
# The fixture pages are gated too: a missing header shot means the header never settled.
for name in splash offline header-dark header-light header-title header-marquee; do
    [ -s "$OUT_DIR/$name.png" ] || fail "screenshot $name.png was not captured"
    size=$(stat -c %s "$OUT_DIR/$name.png")
    [ "$size" -ge 2000 ] || fail "screenshot $name.png is too small ($size bytes)"
done

# The real-site shot is evidence, not a gate: a blank frame is reported with its diagnostics
# instead of failing the job, because the site may refuse to render on a software GPU.
if [ -s "$OUT_DIR/web.png" ] && [ "$(stat -c %s "$OUT_DIR/web.png")" -ge 2000 ]; then
    log "real-site screenshot captured ($(stat -c %s "$OUT_DIR/web.png") bytes)"
else
    log "FINDING: real-site frame stayed blank or was not captured; see web-diagnostics.txt"
fi

measure_cold_start() {
    local apk=$1 label=$2 out=$3
    [ -f "$apk" ] || { log "$label APK not present, skipping cold start"; return 0; }
    : >"$out"
    for run in $(seq 1 "$COLD_START_RUNS"); do
        adb uninstall "$PKG" >/dev/null 2>&1 || true
        adb install -r "$apk" >/dev/null
        adb shell am force-stop "$PKG"
        adb logcat -c
        log "$label cold start run $run"
        adb shell am start -W -n "$PKG/.MainActivity" | tee -a "$out"
        sleep 2
        adb logcat -d -s OpenHandsStartup:V | tee -a "$out"
    done
    log "$label cold start totals: $(grep -o 'TotalTime: [0-9]*' "$out" | awk '{print $2}' | paste -sd, -)"
}

measure_cold_start "$DEBUG_APK" debug cold-start-debug.txt
measure_cold_start "$RELEASE_APK" release cold-start-release.txt

log "screenshots and cold-start measurements captured"
