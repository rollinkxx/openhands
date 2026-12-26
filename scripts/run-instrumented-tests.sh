#!/usr/bin/env bash
# Runs the deterministic instrumented suite on the emulator booted by
# reactivecircus/android-emulator-runner. The action executes `script:` with `sh -c` per line,
# so all logic lives here.
#
#   NETWORK_CONDITION=normal|slow|offline  (default normal)
set -euo pipefail

NETWORK_CONDITION=${NETWORK_CONDITION:-normal}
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

run_tests() {
    log "running connectedDebugAndroidTest (NETWORK_CONDITION=$NETWORK_CONDITION)"
    ./gradlew connectedDebugAndroidTest \
        -Pandroid.testInstrumentationRunnerArguments.notAnnotation=dev.openhands.mobile.ScreenshotOnly,dev.openhands.mobile.ManualPicker,dev.openhands.mobile.DiagnosticOnly \
        --console=plain
}

summarize_results() {
    local total=0 failures=0
    if [ -d "$RESULTS_DIR" ]; then
        total=$(grep -rho 'tests="[0-9]*"' "$RESULTS_DIR" | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
        failures=$(grep -rho 'failures="[0-9]*"' "$RESULTS_DIR" | grep -o '[0-9]*' | awk '{s+=$1} END {print s+0}')
    fi
    log "TESTS condition=$NETWORK_CONDITION run=$total failed=$failures"
    [ "$failures" = "0" ] || fail "instrumentation failures: $failures"
}

main() {
    adb wait-for-device
    log "device uptime at test start: $(adb shell cat /proc/uptime | tr -d '\r')"
    apply_network_condition
    run_tests
    adb logcat -d -s OpenHandsWebDiag:V >web-diag-$NETWORK_CONDITION.txt || true
    summarize_results
}

main "$@"
