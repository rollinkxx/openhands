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

for name in login web offline; do
    if adb shell "run-as $PKG ls files/screenshots/$name.png" >/dev/null 2>&1; then
        adb exec-out "run-as $PKG cat files/screenshots/$name.png" >"$OUT_DIR/$name.png"
        log "pulled $OUT_DIR/$name.png ($(stat -c %s "$OUT_DIR/$name.png") bytes)"
    fi
done
adb shell "run-as $PKG rm -rf files/screenshots" >/dev/null 2>&1 || true

[ "$instrument_rc" -eq 0 ] || { cat instrument.txt; fail "ScreenshotTest failed (exit $instrument_rc)"; }

# A blank frame compresses to a few hundred bytes; anything under 10 KB means no UI was drawn.
for name in login offline; do
    [ -s "$OUT_DIR/$name.png" ] || fail "screenshot $name.png was not captured"
    size=$(stat -c %s "$OUT_DIR/$name.png")
    [ "$size" -ge 10000 ] || fail "screenshot $name.png looks blank ($size bytes)"
done

if [ -n "${OPENHANDS_TEST_TOKEN:-}" ]; then
    [ -s "$OUT_DIR/web.png" ] || fail "real-site screenshot web.png was not captured"
    web_size=$(stat -c %s "$OUT_DIR/web.png")
    [ "$web_size" -ge 10000 ] || fail "screenshot web.png looks blank ($web_size bytes)"
fi

log "screenshots captured"
