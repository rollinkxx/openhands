package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic login and WebView tests against [FakeServer]. No real network is used, so this
 * suite runs unchanged with networking disabled. Every wait polls [AppStatus]; no fixed sleeps.
 */
@RunWith(AndroidJUnit4::class)
class LoginFlowTest {

    private lateinit var server: FakeServer

    @Before
    fun setUp() {
        server = FakeServer().also { it.start() }
        clearStoredAuth()
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server.close()
        clearStoredAuth()
        AppStatus.reset()
    }

    @Test
    fun emptyTokenIsRejectedWithoutNetworkCall() {
        launch {
            awaitScreen(AppScreen.LOGIN)
            click(R.id.loginButton)
            awaitCondition("empty-token error was not shown") {
                textOf(R.id.loginError).contains(getString(R.string.error_token_empty))
            }
            assertTrue("empty token must not reach the API", !server.hasServed("/api/v1/users/me"))
        }
    }

    @Test
    fun wrongTokenSurfaces401() {
        server.meStatus = 401
        launch {
            awaitScreen(AppScreen.LOGIN)
            submitToken("sk-oh-wrong-token")
            awaitCondition("auth did not reject with 401") { AppStatus.auth == AuthStatus.Rejected(401) }
            awaitCondition("401 text was not shown") { textOf(R.id.loginError).contains("401") }
            onView(withId(R.id.loginError)).check(matches(isDisplayed()))
            assertTrue("expected a validation call", server.hasServed("/api/v1/users/me"))
        }
    }

    @Test
    fun validTokenOpensWebView() {
        launch { loginAndAwaitWeb() }
    }

    @Test
    fun pageIsLoadedFromServer() {
        launch {
            loginAndAwaitWeb()
            awaitCondition("page never finished loading") { AppStatus.web == WebStatus.Loaded }
            assertTrue("page was never requested", server.hasServed("/"))
        }
    }

    @Test
    fun storedTokenSkipsLoginOnRelaunch() {
        launch { loginAndAwaitWeb() }
        launch { awaitScreen(AppScreen.WEB) }
    }

    @Test
    fun rotationKeepsWebScreen() {
        launch {
            awaitScreen(AppScreen.LOGIN)
            submitToken(VALID_TOKEN)
            awaitScreen(AppScreen.WEB)
            recreate()
            awaitScreen(AppScreen.WEB)
            awaitCondition("WebView was lost after recreation") { webViewChildCount() > 0 }
        }
    }

    @Test
    fun reloadWithoutServerShowsRetryPanel() {
        launch {
            loginAndAwaitWeb()
            awaitCondition("page never finished loading") { AppStatus.web == WebStatus.Loaded }
            server.close()

            click(R.id.toolbarReload)
            awaitCondition("reload did not report a main-frame error") { AppStatus.web is WebStatus.Error }
            awaitCondition("retry panel did not appear") { visibilityOf(R.id.offlinePanel) == View.VISIBLE }
            onView(withId(R.id.offlineRetry)).check(matches(isDisplayed()))

            val attemptsBefore = AppStatus.webLoadAttempts
            click(R.id.offlineRetry)
            awaitCondition("retry did not start a new load") { AppStatus.webLoadAttempts > attemptsBefore }
            awaitCondition("retry did not fail again") { AppStatus.web is WebStatus.Error }
            awaitCondition("retry panel did not come back") { visibilityOf(R.id.offlinePanel) == View.VISIBLE }
        }
    }

    @Test
    fun httpErrorKeepsServerContentAndHidesRetryPanel() {
        server.pageStatus = 500
        launch {
            loginAndAwaitWeb()
            awaitCondition("HTTP 500 page never finished loading") { AppStatus.web == WebStatus.Loaded }
            awaitCondition("WebView was not kept for the HTTP error page") { webViewChildCount() > 0 }
            awaitCondition("HTTP error must not show the retry panel") {
                visibilityOf(R.id.offlinePanel) == View.GONE
            }
        }
    }

    @Test
    fun logoutReturnsToLogin() {
        launch {
            loginAndAwaitWeb()
            click(R.id.toolbarLogout)
            awaitScreen(AppScreen.LOGIN)
            awaitCondition("stale error text survived logout") { visibilityOf(R.id.loginError) == View.GONE }
        }
    }

    // region helpers

    private fun launch(block: ActivityScenario<MainActivity>.() -> Unit) {
        launchActivity().use { scenario -> scenario.block() }
    }

    private fun launchActivity(): ActivityScenario<MainActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, server.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, server.baseUrl + "/")
        }
        return ActivityScenario.launch(intent)
    }

    private fun ActivityScenario<MainActivity>.loginAndAwaitWeb() {
        awaitScreen(AppScreen.LOGIN)
        submitToken(VALID_TOKEN)
        awaitScreen(AppScreen.WEB)
        awaitCondition("token validation never reached the fake server") {
            server.hasServed("/api/v1/users/me")
        }
        awaitCondition("WebView was never created") { webViewChildCount() > 0 }
    }

    private fun ActivityScenario<MainActivity>.submitToken(token: String) {
        onActivity { activity ->
            activity.findViewById<EditText>(R.id.tokenInput).setText(token)
            activity.findViewById<View>(R.id.loginButton).performClick()
        }
        awaitCondition("auth status never left Validating") {
            AppStatus.auth != AuthStatus.Validating && AppStatus.auth != AuthStatus.Idle
        }
    }

    private fun ActivityScenario<MainActivity>.click(viewId: Int) {
        onActivity { it.findViewById<View>(viewId).performClick() }
    }

    private fun ActivityScenario<MainActivity>.awaitScreen(screen: AppScreen, timeoutMs: Long = 15_000L) {
        awaitCondition("screen $screen was not reached", timeoutMs) { AppStatus.screen == screen }
    }

    private fun ActivityScenario<MainActivity>.awaitCondition(
        reason: String,
        timeoutMs: Long = 15_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(POLL_INTERVAL_MS)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }

    private fun ActivityScenario<MainActivity>.webViewChildCount(): Int {
        var count = 0
        onActivity { activity ->
            count = activity.findViewById<FrameLayout>(R.id.webContainer)?.childCount ?: 0
        }
        return count
    }

    private fun ActivityScenario<MainActivity>.visibilityOf(viewId: Int): Int {
        var visibility = View.GONE
        onActivity { visibility = it.findViewById<View>(viewId).visibility }
        return visibility
    }

    private fun ActivityScenario<MainActivity>.textOf(viewId: Int): String {
        var text = ""
        onActivity { text = it.findViewById<android.widget.TextView>(viewId).text?.toString().orEmpty() }
        return text
    }

    private fun getString(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun clearStoredAuth() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    private companion object {
        const val VALID_TOKEN = "sk-oh-test-token"
        const val POLL_INTERVAL_MS = 100L
    }

    // endregion
}
