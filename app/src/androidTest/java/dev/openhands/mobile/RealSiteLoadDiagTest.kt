package dev.openhands.mobile

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Diagnostic only: loads the real site (no debug extras) and records whether the page reaches
 * [WebStatus.Loaded] and whether the single page app then paints real content. It never asserts
 * the outcome, because a page stuck on the loading spinner is the finding to report.
 *
 * Run one scenario at a time so logcat can be cleared and dumped per attempt:
 *
 * ```
 * adb shell am instrument -w -e screenshots true \
 *   -e class dev.openhands.mobile.RealSiteLoadDiagTest#scenario1_coldLoadRealSite \
 *   dev.openhands.mobile.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
@DiagnosticOnly
class RealSiteLoadDiagTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val api = Build.VERSION.SDK_INT

    @Before
    fun setUp() {
        clearCookies()
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        clearCookies()
        AppStatus.reset()
    }

    /** Scenario 1: cold launch against the real site, wait up to 60 s for Loaded. */
    @Test
    fun scenario1_coldLoadRealSite() {
        val launchAt = SystemClock.uptimeMillis()
        val deadline = launchAt + 60_000L
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reachedWeb = awaitUntil(deadline) { AppStatus.screen == AppScreen.WEB }
            val loaded = awaitUntil(deadline) { AppStatus.web == WebStatus.Loaded }
            val elapsed = SystemClock.uptimeMillis() - launchAt

            val observed = observe(scenario, "s1", 8_000L)
            Screenshots.captureNow("diag-s1-api$api")

            Log.i(
                TAG,
                "DIAG_RESULT scenario=1 api=$api reachedWeb=$reachedWeb loaded=$loaded " +
                    "elapsedMs=$elapsed $observed webView=${webViewState(scenario)} " +
                    AppStatus.describe(),
            )
        }
    }

    /**
     * Scenario 2: background the activity while the page is still Loading, hold it in CREATED for
     * 3 s, bring it back to RESUMED, then wait up to 30 s for Loaded and watch the content.
     */
    @Test
    fun scenario2_backgroundWhileLoading() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reachedWeb = await(30_000L) { AppStatus.screen == AppScreen.WEB }
            val sawLoading = await(30_000L) { AppStatus.web == WebStatus.Loading }
            if (AppStatus.web == WebStatus.Loaded) {
                Log.i(TAG, "DIAG_RESULT scenario=2 api=$api result=AlreadyLoadedBeforeBackground " +
                    "reachedWeb=$reachedWeb sawLoading=$sawLoading ${AppStatus.describe()}")
                return@use
            }

            val attemptsBefore = AppStatus.webLoadAttempts
            val pauseAt = SystemClock.uptimeMillis()
            scenario.moveToState(Lifecycle.State.CREATED)
            val stateAfterPause = AppStatus.web
            Thread.sleep(3_000L)
            val stateWhilePaused = AppStatus.web
            val attemptsWhilePaused = AppStatus.webLoadAttempts

            scenario.moveToState(Lifecycle.State.RESUMED)
            val resumedAt = SystemClock.uptimeMillis()
            val loaded = await(30_000L) { AppStatus.web == WebStatus.Loaded }
            val elapsedAfterResume = SystemClock.uptimeMillis() - resumedAt
            val elapsedSincePause = SystemClock.uptimeMillis() - pauseAt

            val observed = observe(scenario, "s2", 10_000L)
            Screenshots.captureNow("diag-s2-api$api")

            Log.i(
                TAG,
                "DIAG_RESULT scenario=2 api=$api reachedWeb=$reachedWeb sawLoading=$sawLoading " +
                    "stateAfterPause=$stateAfterPause stateWhilePaused=$stateWhilePaused " +
                    "attemptsBefore=$attemptsBefore attemptsWhilePaused=$attemptsWhilePaused " +
                    "loaded=$loaded elapsedAfterResumeMs=$elapsedAfterResume " +
                    "elapsedSincePauseMs=$elapsedSincePause $observed " +
                    "webView=${webViewState(scenario)} ${AppStatus.describe()}",
            )
        }
    }

    /**
     * Isolation A: pause only the global timers while the activity stays RESUMED, so the renderer
     * is not hidden. Tells whether pauseTimers() alone breaks the single page app's route import.
     */
    @Test
    fun scenario3_pauseTimersOnly() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val sawLoading = await(30_000L) { AppStatus.web == WebStatus.Loading }
            if (AppStatus.web == WebStatus.Loaded) {
                Log.i(TAG, "DIAG_RESULT scenario=3 api=$api result=AlreadyLoadedBeforePause " +
                    "sawLoading=$sawLoading ${AppStatus.describe()}")
                return@use
            }
            scenario.onActivity { it.controller.webView?.pauseTimers() }
            val stateAfterPause = AppStatus.web
            Thread.sleep(3_000L)
            val stateWhilePaused = AppStatus.web
            scenario.onActivity { it.controller.webView?.resumeTimers() }
            val loaded = await(30_000L) { AppStatus.web == WebStatus.Loaded }
            val observed = observe(scenario, "s3", 10_000L)
            Screenshots.captureNow("diag-s3-api$api")
            Log.i(TAG, "DIAG_RESULT scenario=3 api=$api sawLoading=$sawLoading " +
                "stateAfterPause=$stateAfterPause stateWhilePaused=$stateWhilePaused " +
                "loaded=$loaded $observed webView=${webViewState(scenario)} ${AppStatus.describe()}")
        }
    }

    /**
     * Isolation B: hide only the WebView while the activity stays RESUMED, so the global timers
     * keep running. Tells whether WebView.onPause() alone breaks the route import.
     */
    @Test
    fun scenario4_webViewOnPauseOnly() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val sawLoading = await(30_000L) { AppStatus.web == WebStatus.Loading }
            if (AppStatus.web == WebStatus.Loaded) {
                Log.i(TAG, "DIAG_RESULT scenario=4 api=$api result=AlreadyLoadedBeforePause " +
                    "sawLoading=$sawLoading ${AppStatus.describe()}")
                return@use
            }
            scenario.onActivity { it.controller.webView?.onPause() }
            val stateAfterPause = AppStatus.web
            Thread.sleep(3_000L)
            val stateWhilePaused = AppStatus.web
            scenario.onActivity { it.controller.webView?.onResume() }
            val loaded = await(30_000L) { AppStatus.web == WebStatus.Loaded }
            val observed = observe(scenario, "s4", 10_000L)
            Screenshots.captureNow("diag-s4-api$api")
            Log.i(TAG, "DIAG_RESULT scenario=4 api=$api sawLoading=$sawLoading " +
                "stateAfterPause=$stateAfterPause stateWhilePaused=$stateWhilePaused " +
                "loaded=$loaded $observed webView=${webViewState(scenario)} ${AppStatus.describe()}")
        }
    }

    /**
     * Scenario 5: background the activity during the splash, before the WebView exists, so the
     * WebView is created while paused (the create() paused branch). Then resume and watch.
     */
    @Test
    fun scenario5_backgroundDuringSplash() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            Thread.sleep(150L)
            scenario.moveToState(Lifecycle.State.CREATED)
            val screenWhilePaused = AppStatus.screen
            Thread.sleep(900L)
            val screenAfterSplashWhilePaused = AppStatus.screen
            scenario.moveToState(Lifecycle.State.RESUMED)
            val loaded = await(60_000L) { AppStatus.web == WebStatus.Loaded }
            val observed = observe(scenario, "s5", 8_000L)
            Screenshots.captureNow("diag-s5-api$api")
            Log.i(TAG, "DIAG_RESULT scenario=5 api=$api screenWhilePaused=$screenWhilePaused " +
                "screenAfterSplashWhilePaused=$screenAfterSplashWhilePaused loaded=$loaded " +
                "$observed webView=${webViewState(scenario)} ${AppStatus.describe()}")
        }
    }

    /**
     * Samples the page for [durationMs] and returns a compact summary: the text length range and
     * the final url. A single page app that is stuck on its spinner keeps a low, flat text length.
     */
    private fun observe(
        scenario: ActivityScenario<MainActivity>,
        label: String,
        durationMs: Long,
    ): String {
        val start = SystemClock.uptimeMillis()
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        var last = 0
        var lastUrl = "?"
        while (SystemClock.uptimeMillis() - start < durationMs) {
            scenario.onActivity { it.controller.probeCurrentPage() }
            Thread.sleep(500L)
            val n = AppStatus.webTextLength
            last = n
            lastUrl = AppStatus.webFinalUrl ?: "?"
            if (n < min) min = n
            if (n > max) max = n
            Log.i(
                TAG,
                "DIAG_OBSERVE scenario=$label api=$api t=${SystemClock.uptimeMillis() - start} " +
                    "textLength=$n url=$lastUrl web=${AppStatus.web}",
            )
        }
        return "observedMin=$min observedMax=$max observedLast=$last observedUrl=$lastUrl"
    }

    private fun webViewState(scenario: ActivityScenario<MainActivity>): String {
        var state = "url=null progress=-1"
        scenario.onActivity { activity ->
            val view = activity.controller.webView
            state = "url=${view?.url} progress=${view?.progress}"
        }
        return state
    }

    private fun await(timeoutMs: Long, predicate: () -> Boolean): Boolean =
        awaitUntil(SystemClock.uptimeMillis() + timeoutMs, predicate)

    private fun awaitUntil(deadlineMs: Long, predicate: () -> Boolean): Boolean {
        while (SystemClock.uptimeMillis() < deadlineMs) {
            if (predicate()) return true
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return predicate()
    }

    private fun clearCookies() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    private companion object {
        const val TAG = "OpenHandsWebDiag"
        const val POLL_INTERVAL_MS = 50L
    }
}
