# AGENTS.md

Android app `dev.openhands.mobile` (Kotlin, View system, single activity).
v1.1.0 status: WebView-only wrapper. There is no in-app login and no stored credential; the
site's own OAuth flow (GitHub, Bitbucket, GitLab) runs inside the WebView. Verified by local
builds, JVM unit tests, Espresso tests and CI emulator runs.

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
| `MainActivity.kt` | activity: splash, web/offline panels, toolbar, sign-out, back handling |
| `UrlPolicy.kt` | internal vs external vs blocked navigation; keeps OAuth hosts (`*.all-hands.dev`, github.com login paths, accounts.google.com) inside the WebView |
| `WebController.kt` | WebView setup (cache mode, renderer priority, debugging off in release), cookie persistence, dark mode, error/reload state |
| `PullToRefreshLayout.kt` | dependency-free pull-to-refresh: drags the WebView down only when the page proved it is at the top |
| `PullDecision.kt` | pure intercept/refresh rules, unit tested; `ScrollProbe` is the page's answer |
| `SurfacePalette.kt` | CSS colour parsing plus WCAG luminance/contrast; picks the header colour and its text colour, unit tested |
| `NetworkWatcher.kt` | `registerDefaultNetworkCallback` wrapper |
| `RetryGate.kt` | one automatic reload per error episode |
| `Preconnect.kt` | background DNS/TLS warm-up for the web app |
| `OpenHandsApp.kt` | cold-start timing splits logged under `OpenHandsStartup`, starts the preconnect |
| `AppStatus.kt` | `screen`/`web` state (`AppScreen`, `WebStatus`) plus `webLoadAttempts`; tests poll this instead of sleeping |

## Tests

```bash
./gradlew testDebugUnitTest          # UrlPolicy, RetryGate
./gradlew assembleDebugAndroidTest   # compiles the Espresso suites
```

- `WebViewFlowTest` runs against `FakeServer` (loopback HTTP), so it needs no internet: page
  load without any login screen, offline panel plus retry, sign-out clearing the site cookie,
  and pull-to-refresh starting a new load. Pull-to-refresh asks the page first
  (`WebController.probeScrollAt` → `elementFromPoint` + ancestor `scrollTop`), because the site
  scrolls inside page containers and the WebView's own `scrollY` stays 0; until the probe answers
  "at the top" the gesture belongs to the page. Every wait polls `AppStatus` with a bounded
  `awaitCondition` (100 ms interval) and the timeout message prints the state actually reached;
  there are no fixed sleeps. Buttons are clicked with `performClick()` on the main thread,
  because Espresso's coordinate click can land on the soft keyboard on API 36.
- `AccessibilityTest` walks the live hierarchy and fails on a clickable control without text or
  `contentDescription`, or smaller than 48dp.
- `ScreenshotTest` is tagged `@ScreenshotOnly` and excluded from the matrix with
  `-Pandroid.testInstrumentationRunnerArguments.notAnnotation=dev.openhands.mobile.ScreenshotOnly`.

## CI

`Lint` stays at 0/0. Instrumentation logic lives in `scripts/run-instrumented-tests.sh`
(`NETWORK_CONDITION` env): emulator-runner executes `script:` line by line through `sh -c`, so
multi-line `if` blocks in the workflow break. The script applies the network condition, runs
Gradle and prints test counts.

`.github/workflows/android-emulator.yml` (push to `main` or `feat/webview-only`, PR to `main`,
`workflow_dispatch`): decode keystore secret, build debug + signed release, verify signature,
enforce the 61,440-byte APK budget, run lint/unit tests, then instrumentation on API 34 and 36
under normal / slow (`-netdelay gsm -netspeed gsm`) / offline conditions, plus a screenshot job
that also measures cold start three times per build (`am start -W` + `OpenHandsStartup` splits).
`.github/workflows/release.yml` builds the signed APK for a `v*` tag and attaches it to the
GitHub Release.

## Notes

- No emulator is possible in this sandbox: `/dev/kvm` is absent. Instrumentation tests are
  compiled here and executed in CI.
- The app holds no credentials: never add token storage, token input or token staging back.
- Lint must stay at 0 errors/0 warnings without a baseline; do not disable R8 or `shrinkResources` to make builds pass.
- Debug-only extras (`debug_api_base`, `debug_web_url`) let instrumentation tests point the app
  at the loopback server; R8 strips them from release builds.
- The retry panel is driven only by main-frame `onReceivedError`. `onPageFinished` dismisses it
  only when that load did not fail, because Chromium also finishes its own error page.
- targetSdk 36 enforces edge-to-edge: `MainActivity.applyWindowInsets()` consumes system bar and
  IME insets.
- `enterWeb()` creates the WebView whenever `controller.webView == null`, so a restored WEB
  screen and the splash path share one code path.
- Cleartext http is debug-only: `app/src/debug/res/xml/network_security_config.xml` allows it for
  127.0.0.1, ::1 and localhost, and `UrlPolicy` treats those hosts as INTERNAL only when
  `BuildConfig.DEBUG`. The release manifest keeps `usesCleartextTraffic="false"`.
- `Startup.mark()` writes `Log.i("OpenHandsStartup", "<ms>ms <label>")` in every build type;
  `adb logcat -s OpenHandsStartup:V` shows the cold-start splits that `am start -W` cannot.
- `scripts/capture-screenshots.sh` runs `ScreenshotTest` via `am instrument` (class annotated
  `@ScreenshotOnly`, excluded from the Gradle suites), pulls splash/web/offline PNGs out of app
  storage before anything is uninstalled, then measures cold start three times for debug and
  release.
- API 31+ splash comes from `values-v31/themes.xml` (`windowSplashScreenBackground`,
  `windowSplashScreenAnimatedIcon`); no splashscreen library is used. The base themes set
  `windowBackground` to the same gradient so API 26-30 never flash white either.

## Orchestration notes

- Long or multi-part work is delegated to a separate conversation in the same sandbox, one task per
  conversation, and each conversation works in its own clone (for example `/tmp/work-<task>`) so
  concurrent git operations never share a worktree.
- The orchestrator merges pull requests, bumps versions, tags and publishes releases. Delegated
  conversations never merge, tag or release.
- Every delegated task ends with a pull request number and a report of STATUS, HASIL, VERIFIKASI and
  CATATAN, including the exact commands and observed output behind each claim.

## Orchestration notes

- Long or multi-part work is delegated to a separate conversation in the same sandbox, one task per
  conversation, and each conversation works in its own clone (for example `/tmp/work-<task>`) so
  concurrent git operations never share a worktree.
- The orchestrator merges pull requests, bumps versions, tags and publishes releases. Delegated
  conversations never merge, tag or release.
- Every delegated task ends with a pull request number and a report of STATUS, HASIL, VERIFIKASI and
  CATATAN, including the exact commands and observed output behind each claim.
