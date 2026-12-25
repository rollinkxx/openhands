package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Deterministic WebView behaviour against a loopback server: no real network involved. */
@RunWith(AndroidJUnit4::class)
class WebViewFlowTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null

    @Before
    fun setUp() {
        clearCookies()
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server?.close()
        clearCookies()
        AppStatus.reset()
    }

    @Test
    fun opensTheSiteWithoutAnyLoginScreen() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("web screen was not reached") { AppStatus.screen == AppScreen.WEB }
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("page title was not probed") { !AppStatus.webTitle.isNullOrEmpty() }
            assertEquals("Uji", AppStatus.webTitle)
            assertTrue("page text was not probed", AppStatus.webTextLength > 0)
            assertTrue("server never served the page", fake.hasServed("/"))
        }
    }

    @Test
    fun transportErrorShowsTheOfflinePanel() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            fake.close()
            scenario.onActivity { it.findViewById<View>(R.id.toolbarReload).performClick() }
            scenario.awaitCondition("offline panel did not appear") {
                AppStatus.web is WebStatus.Error && scenario.panelVisible()
            }
            scenario.onActivity { it.findViewById<View>(R.id.offlineRetry).performClick() }
            scenario.awaitCondition("retry did not start a new load") {
                AppStatus.webLoadAttempts >= 3
            }
        }
    }

    @Test
    fun signOutClearsTheSiteCookieAndReloads() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                CookieManager.getInstance().setCookie(fake.baseUrl, "session=abc123")
                CookieManager.getInstance().flush()
            }
            assertTrue("cookie was not stored", scenario.cookieFor(fake.baseUrl).orEmpty().contains("session=abc123"))

            val attemptsBefore = AppStatus.webLoadAttempts
            scenario.onActivity { it.findViewById<View>(R.id.toolbarLogout).performClick() }
            scenario.awaitCondition("sign out did not reload the site") {
                AppStatus.webLoadAttempts > attemptsBefore
            }
            scenario.awaitCondition("cookie survived sign out") {
                scenario.cookieFor(fake.baseUrl).isNullOrEmpty()
            }
        }
    }

    @Test
    fun pullToRefreshReloadsThePage() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            val attemptsBefore = AppStatus.webLoadAttempts
            scenario.onActivity { activity ->
                val pull = activity.findViewById<View>(R.id.pullToRefresh)
                val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 200f, 200f, 0)
                val move = MotionEvent.obtain(0L, 120L, MotionEvent.ACTION_MOVE, 200f, 700f, 0)
                val up = MotionEvent.obtain(0L, 240L, MotionEvent.ACTION_UP, 200f, 700f, 0)
                pull.dispatchTouchEvent(down)
                pull.dispatchTouchEvent(move)
                pull.dispatchTouchEvent(up)
                down.recycle()
                move.recycle()
                up.recycle()
            }
            scenario.awaitCondition("pull to refresh did not reload") {
                AppStatus.webLoadAttempts > attemptsBefore
            }
        }
    }

    private fun startServer(): FakeServer = FakeServer().also {
        it.start()
        server = it
    }

    private fun intentFor(fake: FakeServer) = Intent(context, MainActivity::class.java).apply {
        putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
        putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
    }

    private fun clearCookies() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    private fun ActivityScenario<MainActivity>.panelVisible(): Boolean {
        var visible = false
        onActivity { activity ->
            visible = activity.findViewById<View>(R.id.offlinePanel).visibility == View.VISIBLE
        }
        return visible
    }

    private fun ActivityScenario<MainActivity>.cookieFor(url: String): String? {
        var cookie: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            cookie = CookieManager.getInstance().getCookie(url)
        }
        return cookie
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
        const val POLL_INTERVAL_MS = 100L
    }
}
