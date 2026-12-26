#!/usr/bin/env bash
# Runs the forensic audit suites on the emulator booted by reactivecircus/android-emulator-runner.
# The audit tests assert the *correct* behaviour of the findings, so they are expected to fail; the
# per-test failure messages are the evidence. Each class runs in its own Gradle invocation so a
# process crash in one (T7 creates a WebView on a destroyed activity) cannot hide the others.
#
#   AUDIT_REPEAT=1|2  (default 1) run the whole suite this many times to gauge stability
set -uo pipefail

AUDIT_REPEAT=${AUDIT_REPEAT:-1}
RESULTS_DIR=app/build/outputs/androidTest-results/connected
OUT_DIR=audit-results
CLASSES=(
    dev.openhands.mobile.ForensicAuditTest
    dev.openhands.mobile.SplashRunnableAuditTest
)

log() { printf '==> %s\n' "$*"; }

run_class() {
    local class="$1"
    local tag="$2"
    log "running $class ($tag)"
    ./gradlew connectedDebugAndroidTest \
        -Pandroid.testInstrumentationRunnerArguments.class="$class" \
        --console=plain
    local status=$?
    if [ -d "$RESULTS_DIR" ]; then
        mkdir -p "$OUT_DIR/$tag"
        cp -r "$RESULTS_DIR"/. "$OUT_DIR/$tag"/ 2>/dev/null || true
    fi
    return $status
}

print_results() {
    local dir="$1"
    if [ -d "$dir" ]; then
        log "per-test results ($dir)"
        grep -rho 'testcase name="[^"]*"' "$dir" || true
        log "failure messages ($dir)"
        grep -rho 'failure message="[^"]*"' "$dir" || true
    fi
}

main() {
    adb wait-for-device
    local overall=0
    local pass
    for pass in $(seq 1 "$AUDIT_REPEAT"); do
        log "audit pass $pass/$AUDIT_REPEAT"
        local class
        for class in "${CLASSES[@]}"; do
            local short="${class##*.}"
            run_class "$class" "pass${pass}-${short}" || overall=1
            print_results "$OUT_DIR/pass${pass}-${short}"
        done
    done
    adb logcat -d -s OpenHandsWebDiag:V >audit-web-diag.txt || true
    exit "$overall"
}

main "$@"
