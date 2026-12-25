package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic login and WebView tests against [FakeServer]. No real network is used,
 * so this suite runs unchanged in CI with networking disabled.
 */
@RunWith(AndroidJUnit4::class)
class LoginFlowTest {

    private lateinit var server: FakeServer

    @Before
    fun setUp() {
        server = FakeServer().also { it.start() }
        clearStoredAuth()
    }

    @After
    fun tearDown() {
        server.close()
        clearStoredAuth()
    }

    @Test
    fun emptyTokenIsRejectedWithoutNetworkCall() {
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            onView(withId(R.id.loginButton)).perform(click())
            onView(withId(R.id.loginError))
                .check(matches(withText(R.string.error_token_empty)))
            assertTrue(!server.hasServed("/api/v1/users/me"))
        }
    }

    @Test
    fun wrongTokenSurfaces401() {
        server.meStatus = 401
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            onView(withId(R.id.tokenInput)).perform(typeText("sk-oh-wrong-token"))
            onView(withId(R.id.loginButton)).perform(click())
            onView(withId(R.id.loginError)).check(matches(withText(containsString("401"))))
        }
    }

    @Test
    fun validTokenOpensWebView() {
        loginAndAwaitWeb()
    }

    @Test
    fun pageIsLoadedFromServer() {
        loginAndAwaitWeb()
        waitUntil("halaman tidak pernah diminta") { server.hasServed("/") }
    }

    @Test
    fun storedTokenSkipsLoginOnRelaunch() {
        loginAndAwaitWeb()
        launch().use { second ->
            second.waitUntilView(R.id.webContainer)
        }
    }

    @Test
    fun rotationKeepsWebScreen() {
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            login(scenario)
            scenario.waitUntilView(R.id.webContainer)
            scenario.recreate()
            scenario.waitUntilView(R.id.webContainer)
            scenario.onActivity { activity ->
                val container = activity.findViewById<FrameLayout>(R.id.webContainer)
                assertTrue("WebView hilang setelah rotasi", container.childCount > 0)
            }
        }
    }

    @Test
    fun reloadWithoutServerShowsRetryPanel() {
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            login(scenario)
            scenario.waitUntilView(R.id.webContainer)
            waitUntil("halaman awal tidak termuat") { server.hasServed("/") }

            server.close()
            onView(withId(R.id.toolbarReload)).perform(click())
            scenario.waitUntilView(R.id.offlinePanel)
            onView(withId(R.id.offlineRetry)).check(matches(isDisplayed())).perform(click())
            scenario.waitUntilView(R.id.offlinePanel)
        }
    }

    @Test
    fun logoutReturnsToLogin() {
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            login(scenario)
            scenario.waitUntilView(R.id.webContainer)
            onView(withId(R.id.toolbarLogout)).perform(click())
            scenario.waitUntilView(R.id.loginContainer)
        }
    }

    private fun loginAndAwaitWeb() {
        launch().use { scenario ->
            scenario.waitUntilView(R.id.loginContainer)
            login(scenario)
            scenario.waitUntilView(R.id.webContainer)
            waitUntil("validasi token tidak pernah sampai ke server") {
                server.hasServed("/api/v1/users/me")
            }
            scenario.onActivity { activity ->
                val container = activity.findViewById<FrameLayout>(R.id.webContainer)
                assertTrue("WebView tidak dibuat", container.childCount > 0)
            }
        }
    }

    private fun login(scenario: ActivityScenario<MainActivity>) {
        onView(withId(R.id.tokenInput)).perform(typeText("sk-oh-test-token"))
        onView(withId(R.id.loginButton)).perform(click())
        scenario.waitUntilView(R.id.loginContainer, visible = false)
    }

    private fun launch(): ActivityScenario<MainActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, server.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, server.baseUrl + "/")
        }
        return ActivityScenario.launch(intent)
    }

    private fun clearStoredAuth() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    private fun waitUntil(reason: String, timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(50L)
        }
        fail("Timeout: $reason")
    }

    private fun ActivityScenario<MainActivity>.waitUntilView(
        viewId: Int,
        visible: Boolean = true,
        timeoutMs: Long = 10_000L,
    ) {
        waitUntil("view $viewId tidak mencapai visibilitas yang diharapkan") {
            var matched = false
            onActivity { activity ->
                val view = activity.findViewById<View>(viewId)
                val expected = if (visible) View.VISIBLE else View.GONE
                matched = view != null && view.visibility == expected
            }
            matched
        }
    }
}
