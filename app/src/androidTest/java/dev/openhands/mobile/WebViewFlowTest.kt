package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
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

    /**
     * v1.1.4 regression: pausing the activity while the first page was still loading called
     * WebView.pauseTimers(), which also stops parsing, and the page never reached Loaded. The
     * activity must not touch the timers of a page that has not finished loading.
     */
    @Test
    fun pageStillLoadsAfterBackgroundingWhileLoading() {
        val fake = startServer()
        fake.bodyDelayMs = 1_500
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page never started loading") {
                AppStatus.web == WebStatus.Loading
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            Thread.sleep(2_000)
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.awaitCondition("page did not finish loading after the activity came back") {
                AppStatus.web == WebStatus.Loaded
            }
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
    fun refreshHookReloadsThePage() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            val attemptsBefore = AppStatus.webLoadAttempts
            scenario.onActivity { activity ->
                activity.findViewById<PullToRefreshLayout>(R.id.pullToRefresh).requestReloadForTest()
            }
            scenario.awaitCondition("the refresh hook did not reload") {
                AppStatus.webLoadAttempts > attemptsBefore
            }
        }
    }

    @Test
    fun pullGestureReloadsThePage() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            val attemptsBefore = AppStatus.webLoadAttempts

            // A real multi-step swipe through the input system, not a single synthetic event.
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val width = device.displayWidth
            val height = device.displayHeight
            val startY = (height * 0.25f).toInt()
            val endY = (height * 0.75f).toInt()
            device.swipe(width / 2, startY, width / 2, endY, SWIPE_STEPS)
            Log.i("OpenHandsWebDiag", "swipe $width x $startY->$endY steps=$SWIPE_STEPS")

            scenario.awaitCondition("the pull gesture did not reload") {
                AppStatus.webLoadAttempts > attemptsBefore
            }
        }
    }

    /**
     * The reported bug: a conversation scrolled inside a page container must keep the gesture.
     * The WebView's own scrollY is 0 here, so only the page probe can tell the difference.
     */
    @Test
    fun pullInsideAScrolledContainerDoesNotReload() {
        val fake = startServer()
        fake.pageHtml = FakeServer.DEEP_SCROLL_PAGE
        ActivityScenario.launch<MainActivity>(intentFor(fake, path = "/deep")).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("page title was not probed") { !AppStatus.webTitle.isNullOrEmpty() }

            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val width = device.displayWidth
            val height = device.displayHeight

            // Finger up: scroll the inner container down.
            device.swipe(width / 2, (height * 0.75f).toInt(), width / 2, (height * 0.35f).toInt(), SWIPE_STEPS)
            val scrolledTo = scenario.awaitScrollTop("container did not scroll")
            assertTrue("container did not scroll: scrollTop=$scrolledTo", scrolledTo > 0)

            val loadsBefore = AppStatus.webLoadAttempts
            // Finger down: the user wants the earlier messages, not a refresh.
            device.swipe(width / 2, (height * 0.35f).toInt(), width / 2, (height * 0.75f).toInt(), SWIPE_STEPS)

            val afterPull = scenario.scrollTop()
            assertTrue(
                "scrollTop did not decrease: $scrolledTo -> $afterPull",
                afterPull < scrolledTo,
            )
            assertEquals(
                "pulling inside a scrolled container reloaded the page",
                loadsBefore,
                AppStatus.webLoadAttempts,
            )
        }
    }

    /** The gesture must still work when the page really is at the top. */
    @Test
    fun pullAtTheTopOfAShortPageReloads() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            assertEquals("page was not at the top", 0, scenario.scrollTop())

            val loadsBefore = AppStatus.webLoadAttempts
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val width = device.displayWidth
            val height = device.displayHeight
            device.swipe(width / 2, (height * 0.25f).toInt(), width / 2, (height * 0.75f).toInt(), SWIPE_STEPS)

            scenario.awaitCondition("the pull gesture did not reload") {
                AppStatus.webLoadAttempts > loadsBefore
            }
        }
    }

    /** A pull that starts in the header area, at the top of the page, must refresh. */
    @Test
    fun pullFromTheHeaderAtTheTopReloads() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            assertEquals("page was not at the top", 0, scenario.scrollTop())

            val loadsBefore = AppStatus.webLoadAttempts
            val bounds = scenario.pullLayoutBounds()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val x = bounds.left + bounds.width / 2
            val startY = bounds.top + (bounds.height * 0.15f).toInt()
            val endY = startY + (bounds.height * 0.5f).toInt()
            device.swipe(x, startY, x, endY, SWIPE_STEPS)

            scenario.awaitCondition("a header pull at the top did not reload") {
                AppStatus.webLoadAttempts > loadsBefore
            }
        }
    }

    /** A pull that starts in the middle of the page must never refresh, even at the top. */
    @Test
    fun pullFromTheMiddleAtTheTopDoesNotReload() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            assertEquals("page was not at the top", 0, scenario.scrollTop())

            val loadsBefore = AppStatus.webLoadAttempts
            val bounds = scenario.pullLayoutBounds()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val x = bounds.left + bounds.width / 2
            val startY = bounds.top + (bounds.height * 0.6f).toInt()
            val endY = startY + (bounds.height * 0.35f).toInt()
            device.swipe(x, startY, x, endY, SWIPE_STEPS)

            assertNoReloadWithin(loadsBefore, "a pull from the middle reloaded the page")
        }
    }

    /** A horizontal swipe in the header area must not refresh. */
    @Test
    fun horizontalSwipeInTheHeaderDoesNotReload() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            assertEquals("page was not at the top", 0, scenario.scrollTop())

            val loadsBefore = AppStatus.webLoadAttempts
            val bounds = scenario.pullLayoutBounds()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val y = bounds.top + (bounds.height * 0.15f).toInt()
            val startX = bounds.left + (bounds.width * 0.2f).toInt()
            val endX = bounds.left + (bounds.width * 0.8f).toInt()
            device.swipe(startX, y, endX, y, SWIPE_STEPS)

            assertNoReloadWithin(loadsBefore, "a horizontal swipe in the header reloaded the page")
        }
    }

    /** A header pull shorter than the 96dp trigger must not refresh. */
    @Test
    fun shortPullFromTheHeaderDoesNotReload() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            assertEquals("page was not at the top", 0, scenario.scrollTop())

            val loadsBefore = AppStatus.webLoadAttempts
            val bounds = scenario.pullLayoutBounds()
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val x = bounds.left + bounds.width / 2
            val startY = bounds.top + (bounds.height * 0.15f).toInt()
            val endY = startY + (40f * context.resources.displayMetrics.density).toInt()
            device.swipe(x, startY, x, endY, SWIPE_STEPS)

            assertNoReloadWithin(loadsBefore, "a 40dp header pull reloaded the page")
        }
    }

    /** A header pull while the page is already scrolled must not refresh. */
    @Test
    fun pullFromTheHeaderWhenScrolledDoesNotReload() {
        val fake = startServer()
        fake.pageHtml = FakeServer.DEEP_SCROLL_PAGE
        ActivityScenario.launch<MainActivity>(intentFor(fake, path = "/deep")).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("page title was not probed") { !AppStatus.webTitle.isNullOrEmpty() }

            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val width = device.displayWidth
            val height = device.displayHeight

            // Finger up: scroll the inner container down.
            device.swipe(width / 2, (height * 0.75f).toInt(), width / 2, (height * 0.35f).toInt(), SWIPE_STEPS)
            val scrolledTo = scenario.awaitScrollTop("container did not scroll")
            assertTrue("container did not scroll: scrollTop=$scrolledTo", scrolledTo > 0)

            val loadsBefore = AppStatus.webLoadAttempts
            val bounds = scenario.pullLayoutBounds()
            val x = bounds.left + bounds.width / 2
            val startY = bounds.top + (bounds.height * 0.15f).toInt()
            val endY = startY + (bounds.height * 0.5f).toInt()
            device.swipe(x, startY, x, endY, SWIPE_STEPS)

            assertNoReloadWithin(loadsBefore, "a header pull while scrolled reloaded the page")
        }
    }

    private fun startServer(): FakeServer = FakeServer().also {
        it.start()
        server = it
    }

    private fun intentFor(fake: FakeServer, path: String = "/") =
        Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + path)
        }

    private data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int)

    /** The pull layout's on-screen rectangle, so gestures can target the header area precisely. */
    private fun ActivityScenario<MainActivity>.pullLayoutBounds(): Bounds {
        var bounds = Bounds(0, 0, 0, 0)
        onActivity { activity ->
            val view = activity.findViewById<View>(R.id.pullToRefresh)
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            bounds = Bounds(location[0], location[1], view.width, view.height)
        }
        return bounds
    }

    /** Fails if the page reloads within [windowMs]; proves a gesture did not trigger a refresh. */
    private fun assertNoReloadWithin(loadsBefore: Int, reason: String, windowMs: Long = 1_500L) {
        val deadline = SystemClock.uptimeMillis() + windowMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (AppStatus.webLoadAttempts > loadsBefore) {
                fail("$reason (loads ${AppStatus.webLoadAttempts} > $loadsBefore)")
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
    }

    /** Reads the page scroll position; the JS callback runs on the main thread, so wait off it. */
    private fun ActivityScenario<MainActivity>.scrollTop(): Int {
        var value = -1
        val latch = java.util.concurrent.CountDownLatch(1)
        onActivity { activity ->
            activity.controller.evaluateScript(
                "(function(){var w=document.getElementById('wrapper');" +
                    "var se=document.scrollingElement||document.documentElement;" +
                    "return String(w?w.scrollTop:(se?se.scrollTop:0));})()",
            ) { raw ->
                value = raw?.trim('"')?.toFloatOrNull()?.toInt() ?: -1
                latch.countDown()
            }
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return value
    }

    private fun ActivityScenario<MainActivity>.awaitScrollTop(reason: String): Int {
        var value = -1
        awaitCondition(reason) {
            value = scrollTop()
            value > 0
        }
        return value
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
        const val SWIPE_STEPS = 40
    }
}
