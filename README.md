# OpenHands Mobile

Android wrapper for <https://app.all-hands.dev>, packaged as `dev.openhands.mobile`.
The app opens the official site in a hardened WebView; signing in happens on the site itself
through GitHub, Bitbucket or GitLab. The app stores no credentials of its own.

- Kotlin, Android View system, single activity, minSdk 26 / targetSdk 36.
- R8 full mode with resource shrinking in release; release artifacts are always signed.
- Release APK budget: 61,440 bytes, enforced by CI.

## What the app does

| Area | Behaviour |
| --- | --- |
| Start | Splash (system splash on API 31+, in-app splash on 26-30) then the site. |
| Sign in | The site's own OAuth flow inside the WebView; the session cookie stays in the WebView. |
| Sign out | "Keluar situs" clears the WebView cookies and reloads the site. |
| Refresh | Pull down at the top of the page, the toolbar button, or the offline panel's retry. Pulling inside a scrolled conversation scrolls it instead of refreshing. |
| Network | A transport error shows a retry panel; when the network returns the page reloads once. |
| Links | Only `https` on `all-hands.dev` (plus the OAuth providers) stays in the WebView; other links open in the browser. |
| Header | Takes the colour of the page surface, so the app and the site look like one app. Text is white or black, whichever clears 4.5:1 against that colour. |

## Build locally

```bash
source scripts/sandbox-env.sh      # JDK 17 + Android SDK paths for this sandbox
./gradlew assembleDebug
./gradlew lint testDebugUnitTest
```

Release builds require signing credentials:

```bash
export ANDROID_KEYSTORE_PATH=/path/to/release.p12
export ANDROID_KEYSTORE_PASSWORD=...
export ANDROID_KEY_ALIAS=openhands
export ANDROID_KEY_PASSWORD=...
./gradlew assembleRelease
```

Alternatively provide a gitignored `keystore.properties` (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`). Without either source the release build fails on purpose.

## Tests

- `app/src/test` - JVM unit tests for the URL policy and the network-retry gate.
- `app/src/androidTest` - Espresso tests against a loopback HTTP server (`FakeServer`):
  page load, offline panel, sign-out cookie clearing, pull-to-refresh, and an accessibility
  walk that rejects unlabelled or too-small clickable controls.
- `ScreenshotTest` (tagged `@ScreenshotOnly`) captures `splash.png`, `web.png` and `offline.png`
  and is run by the screenshot job, not by the deterministic matrix.

CI (`.github/workflows/android-emulator.yml`) builds the signed APK, runs lint and unit tests,
enforces the APK size budget, then runs the instrumentation suite on API 34/36 emulators under
normal, slow and offline network conditions, plus a screenshot and cold-start job.
`.github/workflows/release.yml` builds the signed APK for a `v*` tag and attaches it to the
GitHub Release.

## History

v1.0.0 shipped an in-app token login. The site authenticates its UI with an OAuth session
cookie, so an API token could open the app but never the site's session; v1.1.0 removes the
token login entirely and relies on the site's own sign-in.
