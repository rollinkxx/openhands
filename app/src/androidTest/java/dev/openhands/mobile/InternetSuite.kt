package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-network suite. Requires `-e openhandsToken <token>` from CI secrets; without it the
 * tests are skipped instead of failing.
 */
@RunWith(AndroidJUnit4::class)
@RequiresInternet
class InternetSuite {

    private val token: String?
        get() = InstrumentationRegistry.getArguments().getString("openhandsToken")

    @Before
    fun setUp() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    @After
    fun tearDown() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun realTokenOpensOfficialSite() {
        val value = token
        assumeTrue("openhandsToken tidak diberikan", !value.isNullOrBlank())
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            waitUntil("login tidak muncul") {
                var visible = false
                scenario.onActivity { visible = it.findViewById<View>(R.id.loginContainer).visibility == View.VISIBLE }
                visible
            }
            onView(withId(R.id.tokenInput)).perform(typeText(value))
            onView(withId(R.id.loginButton)).perform(click())
            waitUntil("WebView tidak muncul dengan token asli") {
                var visible = false
                scenario.onActivity { visible = it.findViewById<View>(R.id.webContainer).visibility == View.VISIBLE }
                visible
            }
        }
    }

    private fun waitUntil(reason: String, timeoutMs: Long = 30_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        throw AssertionError("Timeout: $reason")
    }
}
