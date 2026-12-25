package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Captures layout screenshots for review. Run with
 * `am instrument -w -e screenshots true -e class dev.openhands.mobile.ScreenshotTest ...`.
 *
 * Name scheme: `splash.png` and `login.png` document the app chrome, `web.png` is only written
 * for the real site, and anything produced against FakeServer is prefixed `fixture_`.
 */
@RunWith(AndroidJUnit4::class)
@ScreenshotOnly
class ScreenshotTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null

    @Before
    fun setUp() {
        clearAuth()
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server?.close()
        clearAuth()
        AppStatus.reset()
    }

    @Test
    fun splashLoginAndRealSite() {
        val tokenFile = File(context.filesDir, TOKEN_FILE)
        val token = tokenFile.takeIf { it.isFile }?.readText()?.trim()
        assumeTrue("token file $TOKEN_FILE is missing", !token.isNullOrEmpty())

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // The splash is gone after SPLASH_MIN_MS, so this must not wait for LOGIN first.
            scenario.onActivity { Screenshots.capture("splash") }

            scenario.awaitCondition("login screen was not reached") { AppStatus.screen == AppScreen.LOGIN }
            onView(withId(R.id.tokenInput)).check(matches(isDisplayed()))
            onView(withId(R.id.loginButton)).check(matches(isDisplayed()))
            Screenshots.capture("login")

            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.tokenInput).setText(token)
                activity.findViewById<View>(R.id.loginButton).performClick()
            }
            scenario.awaitCondition("token was not accepted", timeoutMs = 60_000L) {
                AppStatus.auth == AuthStatus.Accepted
            }
            scenario.awaitCondition("web screen was not reached", timeoutMs = 60_000L) {
                AppStatus.screen == AppScreen.WEB
            }
            scenario.awaitCondition("real site did not finish loading", timeoutMs = 90_000L) {
                AppStatus.web == WebStatus.Loaded
            }
            scenario.awaitCondition("renderer never committed the page", timeoutMs = 30_000L) {
                AppStatus.webCommitVisible
            }
            // A screenshot of the real site must provably come from the real site.
            val finalUrl = AppStatus.webFinalUrl.orEmpty()
            assertTrue("web screen is not on the real site: $finalUrl", finalUrl.startsWith(REAL_SITE))

            val textAppeared = scenario.waitForPageText(timeoutMs = 20_000L)
            Log.i(
                "OpenHandsWebDiag",
                "real site diagnostics: textAppeared=$textAppeared ${AppStatus.describe()}",
            )
            scenario.awaitDeferredFrame()
            scenario.onActivity { it.controller.probeCurrentPage() }
            if (!Screenshots.captureFrame("web", allowUniformWithContent = true)) {
                Log.w(
                    "OpenHandsWebDiag",
                    "FINDING real-site frame stayed uniform with no page text: ${AppStatus.describe()}",
                )
            }
        }
    }

    @Test
    fun fixtureWebAndOfflinePanel() {
        val fake = FakeServer().also { it.start() }
        server = fake
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.awaitCondition("login screen was not reached") { AppStatus.screen == AppScreen.LOGIN }
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.tokenInput).setText(FIXTURE_TOKEN)
                activity.findViewById<View>(R.id.loginButton).performClick()
            }
            scenario.awaitCondition("web screen was not reached") { AppStatus.screen == AppScreen.WEB }
            scenario.awaitCondition("fixture page was not loaded") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("fixture page title was not probed") {
                AppStatus.webTitle.isNullOrEmpty().not()
            }
            assertEquals("Uji", AppStatus.webTitle)
            scenario.awaitDeferredFrame()
            Screenshots.capture("fixture_web")

            fake.close()
            scenario.onActivity { it.findViewById<View>(R.id.toolbarReload).performClick() }
            scenario.awaitCondition("offline panel did not appear") {
                var panelVisible = false
                scenario.onActivity { activity ->
                    panelVisible = activity.findViewById<View>(R.id.offlinePanel).visibility == View.VISIBLE
                }
                AppStatus.web is WebStatus.Error && panelVisible
            }
            scenario.awaitDeferredFrame()
            Screenshots.capture("offline")
        }
    }

    private fun clearAuth() {
        context.getSharedPreferences("openhands_auth", Context.MODE_PRIVATE).edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    /**
     * Re-probes the page until it reports text. Returns false instead of failing, because a blank
     * single page app shell is a finding to report, not a test failure.
     */
    private fun ActivityScenario<MainActivity>.waitForPageText(timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastProbe = 0L
        while (SystemClock.uptimeMillis() < deadline) {
            val now = SystemClock.uptimeMillis()
            if (now - lastProbe >= PROBE_INTERVAL_MS) {
                onActivity { it.controller.probeCurrentPage() }
                lastProbe = now
            }
            if (AppStatus.webTextLength > 0) return true
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return AppStatus.webTextLength > 0
    }

    private fun ActivityScenario<MainActivity>.awaitDeferredFrame() {
        val drawn = CountDownLatch(1)
        onActivity { activity ->
            val decor = activity.window.decorView
            decor.postOnAnimation { decor.postOnAnimation { drawn.countDown() } }
        }
        check(drawn.await(10, TimeUnit.SECONDS)) { "decor view never produced a frame" }
    }

    private fun ActivityScenario<MainActivity>.awaitCondition(
        reason: String,
        timeoutMs: Long = 20_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(POLL_INTERVAL_MS)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }

    private companion object {
        const val TOKEN_FILE = "openhands_test_token"
        const val REAL_SITE = "https://app.all-hands.dev"
        const val FIXTURE_TOKEN = "sk-oh-fixture-token"
        const val POLL_INTERVAL_MS = 100L
        const val PROBE_INTERVAL_MS = 500L
    }
}
