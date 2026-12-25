# AGENTS.md

Android app `dev.openhands.mobile` (Kotlin, View system, single activity).
Phase 1 status: token login, WebView shell and tilt UI implemented; verified by local builds,
JVM unit tests, compiled Espresso tests and CI emulator runs.

## Toolchain in this sandbox (no root, no Docker, no KVM)

| Tool | Version | Path |
| --- | --- | --- |
| Temurin JDK | 17.0.21.1+2 | `~/toolchain/jdk-17.0.21.1+2` |
| Android SDK | platform-tools, platforms;android-36, build-tools;36.0.0 | `~/toolchain/android-sdk` |
| Gradle | 8.14.9 via wrapper | `gradlew` (no system Gradle) |
| AGP | 8.13.2 | `build.gradle.kts` |
| Kotlin | 2.2.21 | `build.gradle.kts` |

## Build

```bash
source scripts/sandbox-env.sh   # exports JAVA_HOME/ANDROID_HOME, writes local.properties
./gradlew assembleDebug
./gradlew assembleRelease       # unsigned APK + R8 mapping in app/build/outputs/mapping/release/
./gradlew lint
./gradlew assembleDebugAndroidTest   # compiles the Espresso test, does not run it
```

`local.properties` (contains `sdk.dir`) is gitignored; `scripts/sandbox-env.sh` regenerates it.
Without `JAVA_HOME` the wrapper fails, so always source the script first.

## Signing (release is never unsigned)

`app/build.gradle.kts` reads `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, falling back to a gitignored
`keystore.properties`. Configuration never depends on credentials, so `assembleDebug`, lint and
tests work without them. Any requested task whose name contains `Release`, and the
`packageRelease`/`bundleRelease`/`assembleRelease` tasks themselves, abort with a clear message
when the credentials are missing; an unsigned release APK is never produced. Signing uses APK
signature schemes v2 and v3 (v1 disabled, minSdk 26).

Local sandbox keystore: `~/.openhands/keystore/openhands-release.p12` (alias `openhands`,
PKCS12, RSA 4096, valid until 2526). Password lives in `~/.openhands/keystore/storepass`; never
copy it into the repo or into command output. CI receives it through repository secrets.

## Source layout

| File | Role |
| --- | --- |
| `MainActivity.kt` | activity: login form, splash, web/offline panels, toolbar, back handling |
| `AuthClient.kt` | `GET /api/v1/users/me` with `Authorization: Bearer` |
| `TokenStore.kt` | AES-GCM token at rest via Android Keystore, stored in `openhands_auth` prefs |
| `LoginLimiter.kt` | 5 failures / 5 min window -> 60 s lockout |
| `UrlPolicy.kt` | internal vs external vs blocked navigation; keeps OAuth hosts (`*.all-hands.dev`, github.com login paths, accounts.google.com) inside the WebView |
| `WebController.kt` | WebView setup, cookie persistence, dark mode, error/reload state |
| `TiltFrameLayout.kt` | 3D tilt/parallax shell (cancels own touches so WebView keeps scrolling) |
| `OpenHandsApp.kt` | cold-start timing splits logged under `OpenHandsStartup` |
| `AppStatus.kt` | `screen`/`auth`/`web` state (`AppScreen`, `AuthStatus`, `WebStatus`) plus `webLoadAttempts`; tests poll this instead of sleeping |

## Tests

```bash
./gradlew testDebugUnitTest          # UrlPolicy, LoginLimiter
./gradlew assembleDebugAndroidTest   # compiles Espresso suites
```

- `LoginFlowTest` runs against `FakeServer` (loopback HTTP), so it needs no internet: login
  errors, 401 handling, web load, rotation survival, offline retry panel, HTTP-500 handling and
  logout. Every wait polls `AppStatus` with a bounded `awaitCondition` (100 ms interval) and the
  timeout message prints the state actually reached; there are no fixed sleeps. Buttons are
  clicked with `performClick()` on the main thread, because Espresso's coordinate click can land
  on the soft keyboard on API 36.
- `InternetSuite` is tagged `@RequiresInternet` and validates a real token. CI stages the token
  as a private file, never as a Gradle property or instrumentation argument:
  `printf '%s' "$OPENHANDS_TEST_TOKEN" | adb shell run-as dev.openhands.mobile sh -c 'cat > files/openhands_test_token; chmod 600 files/openhands_test_token'`.
  The test reads `filesDir/openhands_test_token`, deletes it when finished, and the job fails if
  the token shows up in test reports or logcat. It also taps the site's login control and logs
  only the resulting scheme/host/path, to prove the OAuth redirect stays inside the WebView.
- Deterministic runs must exclude it with
  `-Pandroid.testInstrumentationRunnerArguments.notAnnotation=dev.openhands.mobile.RequiresInternet`.

## CI

`Lint` stays at 0/0. Instrumentation logic lives in `scripts/run-instrumented-tests.sh`
(`NETWORK_CONDITION` + `SUITE` env): emulator-runner executes `script:` line by line through
`sh -c`, so multi-line `if` blocks in the workflow break. The script applies the network
condition, stages the token, runs Gradle, scans for leaks and prints test counts.

`.github/workflows/android-emulator.yml` (push to `feat/android-mobile`, `workflow_dispatch`):
decode keystore secret, build debug + signed release, verify signature and print certificate
validity, run lint/unit tests, then instrumentation on API 34 and 36 under normal / slow
(`-netdelay gsm -netspeed gsm`) / offline conditions, plus the real-token suite and a cold-start
measurement (`am start -W` + `OpenHandsStartup` logcat splits).

## Notes

- No emulator is possible in this sandbox: `/dev/kvm` is absent. Instrumentation tests are
  compiled here and executed in CI.
- Never print, log, or commit OpenHands tokens (`sk-oh-...`). Runtime credentials must come from user input or a gitignored local property.
- Lint must stay at 0 errors/0 warnings without a baseline; do not disable R8 or `shrinkResources` to make builds pass.
- Debug-only extras (`debug_api_base`, `debug_web_url`) let instrumentation tests point the app
  at the loopback server; R8 strips them from release builds.
- The retry panel is driven only by main-frame `onReceivedError`. `onPageFinished` dismisses it
  only when that load did not fail, because Chromium also finishes its own error page.
- targetSdk 36 enforces edge-to-edge: `MainActivity.applyWindowInsets()` consumes system bar and
  IME insets, and the login card sits in a ScrollView so the button stays reachable.
- `enterWeb()` creates the WebView whenever `controller.webView == null`, because the login path
  (SPLASH to LOGIN to WEB) never passes through the splash branch that used to create it.
- Cleartext http is debug-only: `app/src/debug/res/xml/network_security_config.xml` allows it for
  127.0.0.1, ::1 and localhost, and `UrlPolicy` treats those hosts as INTERNAL only when
  `BuildConfig.DEBUG`. The release manifest keeps `usesCleartextTraffic="false"`.
- `Startup.mark()` writes `Log.i("OpenHandsStartup", "<ms>ms <label>")` in every build type;
  `adb logcat -s OpenHandsStartup:V` shows the cold-start splits that `am start -W` cannot.
- The token is read from the keystore on the executor, never on the main thread during onCreate.
- `scripts/capture-screenshots.sh` runs `ScreenshotTest` via `am instrument` (class annotated
  `@ScreenshotOnly`, excluded from the Gradle suites) and pulls login/web/offline PNGs out of app
  storage before anything is uninstalled.
- The real-token suite receives its token through `/data/user/0/dev.openhands.mobile/files/`
  written by `run-as` from stdin; `run-as` does not always start in the app data directory, so the
  script writes an absolute path.
