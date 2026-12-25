# OpenHands Mobile

Android client for <https://app.all-hands.dev>, packaged as `dev.openhands.mobile`.
The app validates an OpenHands token (`sk-oh-...`) against the REST API and then hosts the
official site in a hardened WebView with a 3D tilt shell.

- Kotlin, Android View system, single activity, minSdk 26 / targetSdk 36.
- R8 full mode with resource shrinking in release; release artifacts are always signed.
- Tokens are entered at runtime, encrypted with an Android Keystore AES key, and never stored
  in the repository.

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

- `app/src/test` - JVM unit tests for URL policy and the login rate limiter.
- `app/src/androidTest` - Espresso tests against a loopback HTTP server (`FakeServer`), plus a
  real-network suite tagged `@RequiresInternet`; CI stages the token as a private 0600 file via
  `adb shell run-as`, never as a Gradle property or instrumentation argument.

CI (`.github/workflows/android-emulator.yml`) builds the signed APK, runs lint and unit tests,
then runs the instrumentation suites on API 34/36 emulators under normal, slow and offline
network conditions.
