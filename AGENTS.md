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
`keystore.properties`. Any task whose name contains `Release` fails at configuration time when
these are missing, and a missing keystore file fails as well.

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
| `UrlPolicy.kt` | internal vs external vs blocked navigation for the WebView |
| `WebController.kt` | WebView setup, cookie persistence, dark mode, error/reload state |
| `TiltFrameLayout.kt` | 3D tilt/parallax shell (cancels own touches so WebView keeps scrolling) |
| `OpenHandsApp.kt` | cold-start timing splits logged under `OpenHandsStartup` |

## Tests

```bash
./gradlew testDebugUnitTest          # UrlPolicy, LoginLimiter
./gradlew assembleDebugAndroidTest   # compiles Espresso suites
```

- `LoginFlowTest` runs against `FakeServer` (loopback HTTP), so it needs no internet: login
  errors, 401 handling, web load, rotation survival, offline retry panel, logout.
- `InternetSuite` is tagged `@RequiresInternet` and needs the real token:
  `./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.annotation=dev.openhands.mobile.RequiresInternet -Pandroid.testInstrumentationRunnerArguments.openhandsToken=...`
- Deterministic runs must exclude it with
  `-Pandroid.testInstrumentationRunnerArguments.notAnnotation=dev.openhands.mobile.RequiresInternet`.

## CI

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
