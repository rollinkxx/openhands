package dev.openhands.mobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Regression tests for the reported findings T1-T10. Every test asserts the *correct* behaviour, so
 * a failure means the finding came back. They run in the regular CI matrix.
 */
@RunWith(AndroidJUnit4::class)
class ForensicAuditTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null
    private var originalAnimatorScale = "1"

    /** T6 needs the runtime microphone permission the app now declares. */
    @get:Rule
    val audioPermission: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @Before
    fun setUp() {
        clearCookies()
        AppStatus.reset()
        originalAnimatorScale = shell("settings get global animator_duration_scale").ifEmpty { "1" }
    }

    @After
    fun tearDown() {
        shell("settings put global animator_duration_scale $originalAnimatorScale")
        server?.close()
        clearCookies()
        AppStatus.reset()
    }

    // T1: the header cuts the title to 40 characters before the marquee, so the running text never
    // shows the whole name. Correct behaviour: the view holds the full title.
    //
    // The marquee path only runs when the system allows animation, and CI boots the emulator with
    // animations disabled, so this test turns the animator scale on for its own run.
    @Test
    fun t1_headerShowsTheFullConversationTitle() {
        shell("settings put global animator_duration_scale 1")
        val fullTitle = "Perbaiki pemilih berkas yang mengembalikan banyak berkas sekaligus dengan aman"
            .padEnd(80, '.')
        assertEquals("fixture title must be 80 characters", 80, fullTitle.length)
        val fake = startServer(FakeServer.conversationPage(title = fullTitle, text = "Tampilan percakapan"))
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("header never showed a conversation name") {
                val text = scenario.headerText()
                text.isNotEmpty() && text != context.getString(R.string.app_name)
            }
            assertEquals(
                "the header must hold the full 80-char title, not a 40-char cut",
                fullTitle,
                scenario.headerText(),
            )
        }
    }

    // T2: sign-out reloads before the asynchronous cookie removal finishes, so the reload request
    // can still carry the old session cookie. Correct behaviour: the reload carries no cookie.
    @Test
    fun t2_signOutReloadDoesNotCarryTheOldCookie() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                CookieManager.getInstance().setCookie(fake.baseUrl, "session=abc123")
                CookieManager.getInstance().flush()
            }
            scenario.awaitCondition("cookie was not stored") {
                scenario.cookieFor(fake.baseUrl).orEmpty().contains("session=abc123")
            }

            val before = fake.requests.size
            scenario.onActivity { it.findViewById<View>(R.id.toolbarLogout).performClick() }
            scenario.awaitCondition("sign out did not reload the site") {
                fake.requests.drop(before).any { it.path == "/" }
            }
            val reload = fake.requests.drop(before).first { it.path == "/" }
            assertNull(
                "the reload request still carried the old cookie: '${reload.cookie}'",
                reload.cookie,
            )
        }
    }

    // T3: sign-out only drops cookies, never localStorage. Correct behaviour: localStorage is empty
    // after signing out.
    @Test
    fun t3_signOutClearsLocalStorage() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.evalScript("localStorage.setItem('audit','keep'); localStorage.getItem('audit')")
            scenario.awaitCondition("localStorage was not written") {
                scenario.evalScript("localStorage.getItem('audit')")?.contains("keep") == true
            }

            val attemptsBefore = AppStatus.webLoadAttempts
            scenario.onActivity { it.findViewById<View>(R.id.toolbarLogout).performClick() }
            scenario.awaitCondition("sign out did not reload the site") {
                AppStatus.webLoadAttempts > attemptsBefore
            }
            scenario.awaitCondition("page did not finish reloading") { AppStatus.web == WebStatus.Loaded }

            val stored = scenario.evalScript("localStorage.getItem('audit')")
            assertTrue(
                "localStorage survived sign out: '$stored'",
                stored == null || stored == "null" || stored.trim('"').isEmpty(),
            )
        }
    }

    // T4: rotation drops the conversation title from the header. Correct behaviour: the title is
    // still shown after the activity is recreated.
    @Test
    fun t4_rotationKeepsTheConversationTitle() {
        val title = "Rapat Anggaran Q1"
        val fake = startServer(FakeServer.conversationPage(title = title, text = "Tampilan percakapan"))
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("header never showed the conversation name") {
                scenario.headerText() == title
            }
            scenario.recreate()
            scenario.awaitCondition("header lost the conversation name after rotation") {
                scenario.headerText() == title
            }
        }
    }

    // T5: create() with a Bundle that holds no WebView state calls restoreState() and never falls
    // back to loadUrl(), so nothing loads. Correct behaviour: a page is loaded anyway.
    @Test
    fun t5_emptyRestoreStateStillLoadsAPage() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            var url: String? = "unset"
            scenario.onActivity { activity ->
                val container = FrameLayout(activity)
                val progress = ProgressBar(activity)
                val controller = WebController(
                    activity,
                    container,
                    progress,
                    Endpoints(fake.baseUrl, fake.baseUrl + "/"),
                    NoopListener,
                )
                controller.create(Bundle())
                url = controller.webView?.url
                controller.destroy()
            }
            assertNotNull(
                "create() with an empty Bundle restored nothing and loaded nothing (url=$url)",
                url,
            )
        }
    }

    // T6: there is no onPermissionRequest, so the default WebChromeClient denies every microphone
    // request. Correct behaviour: getUserMedia is not rejected with a permission denial.
    @Test
    fun t6_microphoneRequestIsNotDenied() {
        val page = """
            <!doctype html><html><head><title>Mikrofon</title></head><body>
            <h1>Mikrofon</h1>
            <script>
            window.__gum = 'pending';
            if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
              window.__gum = 'no-mediaDevices';
            } else {
              navigator.mediaDevices.getUserMedia({audio:true})
                .then(function(){ window.__gum = 'granted'; })
                .catch(function(e){ window.__gum = 'denied:' + (e && e.name); });
            }
            </script></body></html>
        """.trimIndent()
        val fake = startServer(page)
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("getUserMedia never settled") {
                val value = scenario.evalScript("window.__gum")
                value != null && value != "\"pending\""
            }
            val result = scenario.evalScript("window.__gum").orEmpty().trim('"')
            assertFalse(
                "getUserMedia is not available in this WebView: '$result'",
                result == "no-mediaDevices",
            )
            // The emulator runs with -noaudio, so a granted request can still fail with
            // NotFoundError. The finding is the permission denial, which surfaces as
            // NotAllowedError from the default WebChromeClient.
            assertFalse(
                "the microphone request was denied with NotAllowedError: '$result'",
                result == "denied:NotAllowedError",
            )
        }
    }

    // T8: recover() calls create(null), which loads the web URL, and then loads lastUrl again, so
    // the page is loaded twice. Correct behaviour: exactly one load.
    //
    // The page is opened at /deep so lastUrl (/deep) differs from the web URL (/); with both equal
    // the two loadUrl calls coalesce and the double load is invisible. The first load is cancelled
    // before it reaches the wire, so the fake server only sees one request; the app's own load
    // counter (onPageStarted) is what records both starts.
    @Test
    fun t8_recoverLoadsThePageOnce() {
        val fake = startServer()
        ActivityScenario.launch<MainActivity>(intentFor(fake, path = "/deep")).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            val requestsBefore = fake.requests.count { it.path == "/" || it.path == "/deep" }
            val attemptsBefore = AppStatus.webLoadAttempts
            scenario.onActivity { it.controller.recover() }
            Thread.sleep(2500)
            val requestsAfter = fake.requests.count { it.path == "/" || it.path == "/deep" }
            val attemptsAfter = AppStatus.webLoadAttempts
            assertEquals(
                "recover() must load the page exactly once, but it started " +
                    "${attemptsAfter - attemptsBefore} loads " +
                    "(server page requests=${requestsAfter - requestsBefore})",
                attemptsBefore + 1,
                attemptsAfter,
            )
        }
    }

    // T9: onInterceptTouchEvent starts the scroll probe on every ACTION_DOWN, so a plain tap runs
    // JavaScript. Correct behaviour: a tap without a drag never calls elementFromPoint.
    @Test
    fun t9_tapDoesNotRunTheScrollProbe() {
        val page = """
            <!doctype html><html><head><title>Ketuk</title><style>
            body{margin:0;background:#f5f5f5;color:#111;font:16px/1.5 sans-serif}
            main{padding:16px}
            </style></head><body><main><h1>Ketuk di sini</h1>
            <p>Halaman uji ketukan.</p></main>
            <script>
            window.__probeCount = 0;
            var __origEfp = document.elementFromPoint;
            document.elementFromPoint = function(x, y) {
              window.__probeCount++;
              return __origEfp.call(document, x, y);
            };
            </script></body></html>
        """.trimIndent()
        val fake = startServer(page)
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.evalScript("window.__probeCount = 0")
            Thread.sleep(300)

            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.click(device.displayWidth / 2, device.displayHeight / 2)
            Thread.sleep(1000)

            val count = scenario.evalScript("window.__probeCount")?.trim('"')?.toIntOrNull() ?: -1
            assertEquals(
                "a plain tap must not run the scroll probe, but elementFromPoint was called $count times",
                0,
                count,
            )
        }
    }

    // T10: onPause never calls WebView.pauseTimers(), so JavaScript timers keep running in the
    // background. Correct behaviour: the tick counter stops advancing while paused.
    //
    // STARTED is the paused-but-visible state (onPause called, window still visible), which
    // isolates the missing WebView.pauseTimers() from Chromium's own throttling of a stopped
    // WebView. pauseTimers() stops the timer, but callbacks already queued when the pause lands
    // still run for a moment, so the measurement lets that queue drain and then proves the counter
    // is flat instead of asserting it froze instantly.
    @Test
    fun t10_pausedActivityStopsJavaScriptTimers() {
        val page = """
            <!doctype html><html><head><title>Timer</title></head><body>
            <h1>Timer</h1>
            <script>
            window.__ticks = 0;
            setInterval(function(){ window.__ticks++; }, 100);
            </script></body></html>
        """.trimIndent()
        val fake = startServer(page)
        ActivityScenario.launch<MainActivity>(intentFor(fake)).use { scenario ->
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("timer did not start") { scenario.ticks() > 0 }

            scenario.moveToState(Lifecycle.State.STARTED)

            // Let the callbacks that were already queued when the pause landed run out.
            Thread.sleep(1000)
            val firstSample = scenario.ticks()
            Thread.sleep(1500)
            val secondSample = scenario.ticks()

            assertTrue(
                "the tick counter could not be read while paused: $firstSample",
                firstSample >= 0,
            )
            assertEquals(
                "JavaScript timers kept running while the activity was paused: " +
                    "$firstSample -> $secondSample",
                firstSample,
                secondSample,
            )
            // The old bug ran ~25 ticks in 2 s; a stopped timer is far below that.
            assertTrue(
                "the timer was still running fast while paused: $firstSample ticks",
                firstSample < 25,
            )
        }
    }

    // region helpers

    private fun startServer(page: String = FakeServer.DEFAULT_PAGE): FakeServer =
        FakeServer().also {
            it.pageHtml = page
            it.start()
            server = it
        }

    private fun intentFor(fake: FakeServer, path: String = "/") =
        Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + path)
        }

    private fun ActivityScenario<MainActivity>.headerText(): String {
        var text = ""
        onActivity { text = it.findViewById<TextView>(R.id.toolbarTitle).text.toString() }
        return text
    }

    private fun ActivityScenario<MainActivity>.ticks(): Int =
        evalScript("window.__ticks")?.trim('"')?.toIntOrNull() ?: -1

    /** Runs a script in the page and returns the raw JSON result, or null when it never answered. */
    private fun ActivityScenario<MainActivity>.evalScript(script: String): String? {
        var result: String? = null
        val latch = CountDownLatch(1)
        onActivity { activity ->
            activity.controller.evaluateScript(script) { raw ->
                result = raw
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
        return result
    }

    private fun ActivityScenario<MainActivity>.cookieFor(url: String): String? {
        var cookie: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            cookie = CookieManager.getInstance().getCookie(url)
        }
        return cookie
    }

    private fun clearCookies() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .use { it.readBytes().toString(Charsets.UTF_8) }
            .trim()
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

    private object NoopListener : WebController.Listener {
        override fun onExternalUrl(url: String) {}
        override fun onRendererGone() {}
        override fun onOfflineChanged(offline: Boolean) {}
        override fun onPageLoaded() {}
        override fun onSurfaceColor(body: String?, root: String?) {}
        override fun onConversationTitle(raw: String?) {}
    }

    private companion object {
        const val POLL_INTERVAL_MS = 100L
    }

    // endregion
}
