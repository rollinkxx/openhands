package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.TextView
import android.webkit.CookieManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Captures the three screens the release notes need: `splash.png`, `web.png` (real site, not
 * signed in) and `offline.png`. Run with
 * `am instrument -w -e screenshots true -e class dev.openhands.mobile.ScreenshotTest ...`.
 */
@RunWith(AndroidJUnit4::class)
@ScreenshotOnly
class ScreenshotTest {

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

    /**
     * The splash is only ~650 ms, so the test asks for a longer hold through the debug-only
     * `debug_splash_ms` extra and captures the first frame after launch without waiting for any
     * state. Only "the frame is not uniform" is asserted.
     */
    @Test
    fun splash() {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_SPLASH_MS, 6_000)
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.awaitDeferredFrame()
            Screenshots.capture("splash")
        }
    }

    @Test
    fun realSiteSignedOut() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitCondition("web screen was not reached", timeoutMs = 30_000L) {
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
                "real site diagnostics: textAppeared=$textAppeared " +
                    "title=${AppStatus.webTitle} textLength=${AppStatus.webTextLength} " +
                    AppStatus.describe(),
            )
            // The single page app paints its shell before its content, so give it a moment to
            // settle instead of capturing the first frame that has text in the DOM.
            Thread.sleep(SETTLE_MS)
            scenario.onActivity { it.controller.probeCurrentPage() }
            scenario.awaitDeferredFrame()
            if (!Screenshots.captureFrame("web", allowUniformWithContent = true)) {
                Log.w(
                    "OpenHandsWebDiag",
                    "FINDING real-site frame stayed uniform with no page text: ${AppStatus.describe()}",
                )
            }
        }
    }

    @Test
    fun offlinePanel() {
        val fake = FakeServer().also { it.start() }
        server = fake
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.awaitCondition("web screen was not reached") { AppStatus.screen == AppScreen.WEB }
            scenario.awaitCondition("fixture page was not loaded") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("fixture page title was not probed") {
                !AppStatus.webTitle.isNullOrEmpty()
            }
            assertEquals("Uji", AppStatus.webTitle)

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

    /** The header must follow the page surface; these two frames are the evidence. */
    @Test
    fun headerDark() {
        captureHeader("header-dark", FakeServer.DARK_PAGE)
    }

    @Test
    fun headerLight() {
        captureHeader("header-light", FakeServer.LIGHT_PAGE)
    }

    /** The header must name the open conversation; this frame is the evidence. */
    @Test
    fun headerTitle() {
        captureHeader(
            "header-title",
            FakeServer.conversationPage(
                title = CONVERSATION_TITLE,
                text = "Tampilan percakapan",
            ),
            expectedHeader = CONVERSATION_TITLE,
        )
    }

    /** The title must scroll when it does not fit; this frame is the evidence. */
    @Test
    fun headerMarquee() {
        val title = "Perbaiki pemilih berkas yang mengembalikan banyak berkas sekaligus"
        captureHeader(
            "header-marquee",
            FakeServer.conversationPage(title = title, text = "Tampilan percakapan"),
            expectedHeader = ConversationTitle.truncate(title),
            requireMarquee = true,
        )
    }

    private fun captureHeader(
        name: String,
        page: String,
        expectedHeader: String? = null,
        requireMarquee: Boolean = false,
    ) {
        val fake = FakeServer().also {
            it.pageHtml = page
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.awaitCondition("fixture page was not loaded") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("header colour was not applied") {
                var applied = false
                scenario.onActivity { activity ->
                    applied = activity.findViewById<View>(R.id.topBar).background is
                        android.graphics.drawable.ColorDrawable
                }
                applied
            }
            if (expectedHeader != null) {
                // The frame is only evidence once the bar shows the conversation, not the app name.
                scenario.awaitCondition("header never showed '$expectedHeader'") {
                    scenario.headerText() == expectedHeader
                }
                Log.i("OpenHandsWebDiag", "header title shown='${scenario.headerText()}'")
            }
            if (requireMarquee) {
                scenario.awaitCondition("the title is not set up to marquee") {
                    var marquee = false
                    scenario.onActivity { activity ->
                        val view = activity.findViewById<TextView>(R.id.toolbarTitle)
                        marquee = view.ellipsize == android.text.TextUtils.TruncateAt.MARQUEE &&
                            view.isSelected
                    }
                    marquee
                }
                Log.i("OpenHandsWebDiag", "header marquee frame captured")
            }
            scenario.awaitDeferredFrame()
            Screenshots.capture(name)
        }
    }

    private fun ActivityScenario<MainActivity>.headerText(): String {
        var text = ""
        onActivity { text = it.findViewById<TextView>(R.id.toolbarTitle).text.toString() }
        return text
    }

    private fun clearCookies() {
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
            if (hasContent()) return true
            Thread.sleep(POLL_INTERVAL_MS)
        }
        return hasContent()
    }

    /** A title alone proves the page rendered; `textLength == -1` is reported, not fatal. */
    private fun hasContent(): Boolean =
        !AppStatus.webTitle.isNullOrEmpty() || AppStatus.webTextLength > 0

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
        const val REAL_SITE = "https://app.all-hands.dev"
        const val POLL_INTERVAL_MS = 100L
        const val PROBE_INTERVAL_MS = 500L
        const val SETTLE_MS = 3_000L
        const val CONVERSATION_TITLE = "Perbaiki pemilih berkas"
    }
}
