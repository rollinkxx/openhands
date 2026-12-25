#!/usr/bin/env bash
# Runs instrumented tests on the emulator booted by reactivecircus/android-emulator-runner.
# The action executes `script:` with `sh -c` per line, so all logic lives here.
#
#   NETWORK_CONDITION=normal|slow|offline  (default normal)
#   SUITE=deterministic|internet           (default deterministic)
#   OPENHANDS_TEST_TOKEN                   required for SUITE=internet
set -euo pipefail

PKG=dev.openhands.mobile
NETWORK_CONDITION=${NETWORK_CONDITION:-normal}
SUITE=${SUITE:-deterministic}
TOKEN_STAGE=/data/local/tmp/openhands_test_token
# Absolute path: run-as may not start in the app data directory on newer platform builds.
TOKEN_DIR=/data/user/0/$PKG/files
TOKEN_ABS=$TOKEN_DIR/openhands_test_token
HOST_TOKEN=""
RESULTS_DIR=app/build/outputs/androidTest-results/connected

log() { printf '==> %s\n' "$*"; }
fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

apply_network_condition() {
    case "$NETWORK_CONDITION" in
        normal)
            log "network condition: normal"
            ;;
        offline)
            log "network condition: offline"
            adb shell cmd connectivity airplane-mode enable
            adb shell svc wifi disable
            adb shell svc data disable
            airplane=$(adb shell settings get global airplane_mode_on | tr -d '\r')
            [ "$airplane" = "1" ] || fail "airplane mode is not enabled (got '$airplane')"
            ;;
        slow)
            log "network condition: slow (-netdelay gsm -netspeed gsm passed to the emulator)"
            # The delay/speed are applied by emulator-options at boot. The console query is
            # only a confirmation: on runners without a console auth token it fails, and a
            # failure here would misreport a condition that is already active.
            if status=$(adb emu network status 2>&1); then
                printf '%s\n' "$status"
                grep -q 'gsm' <<<"$status" || log "WARNING: console did not report gsm; emulator-options still applied it"
            else
                log "WARNING: emulator console unavailable ($status); trusting -netdelay/-netspeed options"
            fi
            ;;
        *)
            fail "unknown NETWORK_CONDITION=$NETWORK_CONDITION"
            ;;
    esac
}

stage_token() {
    [ -n "${OPENHANDS_TEST_TOKEN:-}" ] || fail "OPENHANDS_TEST_TOKEN is required for SUITE=internet"

    HOST_TOKEN=$(mktemp)
    chmod 600 "$HOST_TOKEN"
    printf '%s' "$OPENHANDS_TEST_TOKEN" >"$HOST_TOKEN"

    adb push "$HOST_TOKEN" "$TOKEN_STAGE" >/dev/null
    adb shell chmod 600 "$TOKEN_STAGE"
    log "token staged at $TOKEN_STAGE mode 0600"

    # `adb shell` runs with cwd `/` as the shell uid and cannot write app-private paths, so the
    # app writes the file itself from stdin. The token never appears in argv.
    log "run-as cwd: $(adb shell "run-as $PKG pwd" | tr -d '\r')"
    # A freshly installed app has no files/ directory yet: create it before streaming the token.
    adb shell "run-as $PKG mkdir -p $TOKEN_DIR"
    adb shell "run-as $PKG sh -c 'cat > $TOKEN_ABS && chmod 600 $TOKEN_ABS'" <"$HOST_TOKEN"
    adb shell "run-as $PKG ls -l $TOKEN_ABS"

    staged_size=$(adb shell "wc -c < $TOKEN_STAGE" | tr -d ' \r')
    app_size=$(adb shell "run-as $PKG stat -c %s $TOKEN_ABS" | tr -d ' \r')
    [ "$staged_size" = "$app_size" ] || fail "token copy mismatch: staged=$staged_size app=$app_size"

    adb shell rm -f "$TOKEN_STAGE"
    rm -f "$HOST_TOKEN"
    HOST_TOKEN=""
    log "token delivered to app storage ($app_size bytes), staging copy removed"
}

cleanup_token() {
    # Best effort: the app may already be uninstalled by the Gradle cleanup task.
    adb shell rm -f "$TOKEN_STAGE" >/dev/null 2>&1 || true
    [ -n "$HOST_TOKEN" ] && rm -f "$HOST_TOKEN"
    adb shell "run-as $PKG rm -f $TOKEN_ABS" >/dev/null 2>&1 || true
    if adb shell "run-as $PKG ls $TOKEN_ABS" >/dev/null 2>&1; then
        log "WARNING: token file is still on the device after cleanup"
    else
        log "token removed from device storage"
    fi
}

scan_for_token_leaks() {
    [ -n "${OPENHANDS_TEST_TOKEN:-}" ] || return 0
    if grep -RIlF -- "$OPENHANDS_TEST_TOKEN" app/build/reports "$RESULTS_DIR"; then
        fail "token leaked into test artifacts"
    fi
    logcat_dump=$(mktemp)
    adb logcat -d >"$logcat_dump"
    if grep -Fq -- "$OPENHANDS_TEST_TOKEN" "$logcat_dump"; then
        rm -f "$logcat_dump"
        fail "token leaked into logcat"
    fi
    rm -f "$logcat_dump"
    log "token not present in reports or logcat"
}

# Release APK is minified, so it is the honest cold-start number; skipped when it was not built.
measure_release_cold_start() {
    local apk=app/build/outputs/apk/release/app-release.apk
    if [ ! -f "$apk" ]; then
        log "release APK not present, skipping release cold start"
        return 0
    fi
    log "measuring release cold start"
    adb uninstall "$PKG" >/dev/null 2>&1 || true
    adb install -r "$apk"
    adb shell am force-stop "$PKG"
    adb logcat -c
    adb shell am start -W -n "$PKG/.MainActivity" | tee cold-start-release.txt
    sleep 2
    adb logcat -d -s OpenHandsStartup:V | tee startup-splits-release.txt
    adb uninstall "$PKG" >/dev/null 2>&1 || true
}

run_tests() {
    local filter
    if [ "$SUITE" = "internet" ]; then
        filter="-Pandroid.testInstrumentationRunnerArguments.annotation=dev.openhands.mobile.RequiresInternet"
    else
        filter="-Pandroid.testInstrumentationRunnerArguments.notAnnotation=dev.openhands.mobile.RequiresInternet,dev.openhands.mobile.ScreenshotOnly"
    fi
    log "running connectedDebugAndroidTest (SUITE=$SUITE)"
    ./gradlew connectedDebugAndroidTest "$filter" --console=plain
}

summarize_results() {
    local total=0 failures=0
    if [ -d "$RESULTS_DIR" ]; then
        total=$(grep -rho 'tests="[0-9]*"' "$RESULTS_DIR" | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
        failures=$(grep -rho 'failures="[0-9]*"' "$RESULTS_DIR" | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
    fi
    log "TESTS suite=$SUITE run=$total failed=$failures"
    [ "$failures" = "0" ] || fail "instrumentation failures: $failures"
}

main() {
    adb wait-for-device
    log "device uptime at test start: $(adb shell cat /proc/uptime | tr -d '\r')"
    apply_network_condition
    if [ "$SUITE" = "internet" ]; then
        trap cleanup_token EXIT
        log "installing debug APK so the token file can be delivered before tests"
        adb install -r app/build/outputs/apk/debug/app-debug.apk
        stage_token
    fi
    run_tests
    if [ "$SUITE" = "internet" ]; then
        scan_for_token_leaks
        # connectedAndroidTest uninstalls the app, so reinstall it before measuring cold start.
        adb install -r app/build/outputs/apk/debug/app-debug.apk
        adb shell am force-stop "$PKG"
        adb logcat -c
        adb shell am start -W -n "$PKG/.MainActivity" | tee cold-start.txt
        sleep 2
        adb logcat -d -s OpenHandsStartup:V | tee startup-splits.txt
        cleanup_token
        trap - EXIT
        measure_release_cold_start
    fi
    summarize_results
}

main "$@"
