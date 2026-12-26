package dev.openhands.mobile

import android.content.Context
import android.content.Intent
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
 * Diagnostic only: loads the real site (no debug extras) and records whether the page ever
 * reaches [WebStatus.Loaded]. It never asserts the outcome, because a page that stays on the
 * loading spinner is the finding to report, not a test failure.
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

            settleAndProbe(scenario)
            Screenshots.captureNow("diag-s1-api$api")

            Log.i(
                TAG,
                "DIAG_RESULT scenario=1 api=$api reachedWeb=$reachedWeb loaded=$loaded " +
                    "elapsedMs=$elapsed webView=${webViewState(scenario)} ${AppStatus.describe()}",
            )
        }
    }

    /**
     * Scenario 2: background the activity while the page is still Loading, hold it in CREATED for
     * 3 s, bring it back to RESUMED, then wait up to 30 s for Loaded.
     */
    @Test
    fun scenario2_backgroundWhileLoading() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val reachedWeb = await(30_000L) { AppStatus.screen == AppScreen.WEB }
            val sawLoading = await(30_000L) { AppStatus.web == WebStatus.Loading }
            if (AppStatus.web == WebStatus.Loaded) {
                Log.i(
                    TAG,
                    "DIAG_RESULT scenario=2 api=$api result=AlreadyLoadedBeforeBackground " +
                        "reachedWeb=$reachedWeb sawLoading=$sawLoading " +
                        "webView=${webViewState(scenario)} ${AppStatus.describe()}",
                )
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

            settleAndProbe(scenario)
            Screenshots.captureNow("diag-s2-api$api")

            Log.i(
                TAG,
                "DIAG_RESULT scenario=2 api=$api reachedWeb=$reachedWeb sawLoading=$sawLoading " +
                    "stateAfterPause=$stateAfterPause stateWhilePaused=$stateWhilePaused " +
                    "attemptsBefore=$attemptsBefore attemptsWhilePaused=$attemptsWhilePaused " +
                    "loaded=$loaded elapsedAfterResumeMs=$elapsedAfterResume " +
                    "elapsedSincePauseMs=$elapsedSincePause " +
                    "webView=${webViewState(scenario)} ${AppStatus.describe()}",
            )
        }
    }

    private fun settleAndProbe(scenario: ActivityScenario<MainActivity>) {
        // The single page app paints its shell before its content; re-probe so the reported
        // textLength reflects the settled page rather than the first frame.
        repeat(3) {
            scenario.onActivity { it.controller.probeCurrentPage() }
            Thread.sleep(700L)
        }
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
