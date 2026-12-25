#!/usr/bin/env bash
# Captures login, real-site and offline-panel screenshots on the emulator booted by
# reactivecircus/android-emulator-runner. Uses `am instrument` directly so the app stays
# installed while the PNGs are pulled out of its private storage.
#
#   OPENHANDS_TEST_TOKEN  optional; without it the real-site shot is skipped
set -euo pipefail

PKG=dev.openhands.mobile
TEST_PKG=dev.openhands.mobile.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
TOKEN_DIR=/data/user/0/$PKG/files
TOKEN_ABS=$TOKEN_DIR/openhands_test_token
DEBUG_APK=app/build/outputs/apk/debug/app-debug.apk
TEST_APK=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
OUT_DIR=screenshots
HOST_TOKEN=""

log() { printf '==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

cleanup_token() {
    [ -n "$HOST_TOKEN" ] && rm -f "$HOST_TOKEN"
    adb shell "run-as $PKG rm -f $TOKEN_ABS" >/dev/null 2>&1 || true
}

trap cleanup_token EXIT

[ -f "$DEBUG_APK" ] || fail "missing $DEBUG_APK (run ./gradlew assembleDebug assembleDebugAndroidTest)"
[ -f "$TEST_APK" ] || fail "missing $TEST_APK"

mkdir -p "$OUT_DIR"
adb wait-for-device

log "installing app and test APKs"
adb install -r "$DEBUG_APK"
adb install -r "$TEST_APK"

if [ -n "${OPENHANDS_TEST_TOKEN:-}" ]; then
    HOST_TOKEN=$(mktemp)
    chmod 600 "$HOST_TOKEN"
    printf '%s' "$OPENHANDS_TEST_TOKEN" >"$HOST_TOKEN"
    adb shell "run-as $PKG mkdir -p $TOKEN_DIR"
    # The token is streamed over stdin so it never lands in argv or a shell history file.
    adb shell "run-as $PKG sh -c 'cat > $TOKEN_ABS && chmod 600 $TOKEN_ABS'" <"$HOST_TOKEN"
    adb shell "run-as $PKG ls -l $TOKEN_ABS"
else
    log "OPENHANDS_TEST_TOKEN is not set: the real-site screenshot will be skipped"
fi

adb shell am force-stop "$PKG"
log "running ScreenshotTest"
set +e
adb shell am instrument -w \
    -e screenshots true \
    -e class dev.openhands.mobile.ScreenshotTest \
    "$TEST_PKG/$RUNNER" | tee instrument.txt
instrument_rc=${PIPESTATUS[0]}
set -e

for name in splash login web fixture_web offline; do
    if adb shell "run-as $PKG ls files/screenshots/$name.png" >/dev/null 2>&1; then
        adb exec-out "run-as $PKG cat files/screenshots/$name.png" >"$OUT_DIR/$name.png"
        log "pulled $OUT_DIR/$name.png ($(stat -c %s "$OUT_DIR/$name.png") bytes)"
    fi
done
adb shell "run-as $PKG rm -rf files/screenshots" >/dev/null 2>&1 || true

# What the page actually contained, and what the renderer complained about.
adb logcat -d -s OpenHandsWebDiag:V >web-diagnostics.txt || true
adb logcat -d \
    | grep -iE 'chromium|WebViewFactory|cr_|ERR_BLOCKED_BY_|Content Security Policy|net::ERR|renderer' \
    | tail -200 >web-render-log.txt || true
log "web diagnostics:"
cat web-diagnostics.txt
if [ -n "${OPENHANDS_TEST_TOKEN:-}" ]; then
    if grep -qF -- "$OPENHANDS_TEST_TOKEN" web-diagnostics.txt web-render-log.txt 2>/dev/null; then
        fail "token leaked into the web diagnostics"
    fi
fi

[ "$instrument_rc" -eq 0 ] || { cat instrument.txt; fail "ScreenshotTest failed (exit $instrument_rc)"; }

# ScreenshotTest already rejects uniform frames; here only presence and a sane size are checked.
for name in splash login fixture_web offline; do
    [ -s "$OUT_DIR/$name.png" ] || fail "screenshot $name.png was not captured"
    size=$(stat -c %s "$OUT_DIR/$name.png")
    [ "$size" -ge 2000 ] || fail "screenshot $name.png is too small ($size bytes)"
done

# The real-site shot is evidence, not a gate: a blank frame is reported with its diagnostics
# instead of failing the job, because the site may refuse to render without a signed-in session.
if [ -n "${OPENHANDS_TEST_TOKEN:-}" ]; then
    if [ -s "$OUT_DIR/web.png" ] && [ "$(stat -c %s "$OUT_DIR/web.png")" -ge 2000 ]; then
        log "real-site screenshot captured ($(stat -c %s "$OUT_DIR/web.png") bytes)"
    else
        log "FINDING: real-site frame stayed blank or was not captured; see web-diagnostics.txt"
    fi
fi

log "screenshots captured"
