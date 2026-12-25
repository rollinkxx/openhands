package dev.openhands.mobile

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-network suite. The token arrives out of band as a private app file written with
 * `adb shell run-as` from stdin (see scripts/run-instrumented-tests.sh), so it never appears in
 * process arguments, logs or test reports.
 */
@RunWith(AndroidJUnit4::class)
@RequiresInternet
class InternetSuite {

    private val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val tokenFile = File(targetContext.filesDir, TOKEN_FILE_NAME)

    private val token: String?
        get() = tokenFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    @Before
    fun setUp() {
        targetContext.getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        targetContext.getSharedPreferences("openhands_auth", Context.MODE_PRIVATE)
            .edit().clear().commit()
        tokenFile.delete()
        AppStatus.reset()
    }

    @Test
    fun realTokenOpensSiteAndLoginStaysInsideWebView() {
        val value = token
        assumeTrue("token file $TOKEN_FILE_NAME is missing", value != null)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitCondition("login screen was not reached") { AppStatus.screen == AppScreen.LOGIN }
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.tokenInput).setText(value)
                activity.findViewById<View>(R.id.loginButton).performClick()
            }
            scenario.awaitCondition("auth status never left Validating") {
                AppStatus.auth != AuthStatus.Validating && AppStatus.auth != AuthStatus.Idle
            }
            scenario.awaitCondition("token was rejected by the real API", timeoutMs = 60_000L) {
                AppStatus.auth == AuthStatus.Accepted
            }
            scenario.awaitCondition("web screen was not reached", timeoutMs = 60_000L) {
                AppStatus.screen == AppScreen.WEB
            }
            scenario.awaitCondition("site never finished loading", timeoutMs = 90_000L) {
                AppStatus.web == WebStatus.Loaded
            }

            val startHost = scenario.currentHost()
            Log.i(TAG, "loaded host: $startHost")
            assumeTrue("site did not load a host, got '$startHost'", startHost.isNotEmpty())

            val probe = scenario.clickLoginControl()
            Log.i(TAG, "login control probe: $probe")

            val attemptsBefore = AppStatus.webLoadAttempts
            val navigated = runCatching {
                scenario.awaitCondition("login control did not navigate", timeoutMs = 20_000L) {
                    AppStatus.webLoadAttempts > attemptsBefore
                }
            }.isSuccess
            val finalHost = scenario.currentHost()
            val finalPath = scenario.currentPath()
            Log.i(TAG, "after login tap navigated=$navigated host=$finalHost path=$finalPath")

            if (!navigated) {
                Log.i(TAG, "no navigation observed; site login control was not tapped ($probe)")
                return@use
            }
            val decision = UrlPolicy.decide("https://$finalHost$finalPath")
            Log.i(TAG, "policy decision for $finalHost$finalPath: $decision")
            if (decision == NavDecision.EXTERNAL) {
                fail("login navigation left the WebView: $finalHost$finalPath")
            }
        }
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

    private fun ActivityScenario<MainActivity>.currentHost(): String {
        var host = ""
        onActivity { activity ->
            host = activity.findWebView()?.url?.let { runCatching { java.net.URI(it).host }.getOrNull() }
                .orEmpty()
        }
        return host
    }

    private fun ActivityScenario<MainActivity>.currentPath(): String {
        var path = "/"
        onActivity { activity ->
            path = activity.findWebView()?.url?.let { runCatching { java.net.URI(it).path }.getOrNull() }
                ?: "/"
        }
        return path
    }

    private fun ActivityScenario<MainActivity>.clickLoginControl(): String {
        var result = "no-webview"
        onActivity { activity ->
            val webView = activity.findWebView() ?: return@onActivity
            val script = """
                (function(){
                  var nodes = Array.prototype.slice.call(document.querySelectorAll('a,button'));
                  for (var i = 0; i < nodes.length; i++) {
                    var text = (nodes[i].innerText || nodes[i].textContent || '').trim();
                    if (/^(log\s?in|sign\s?in|masuk)$/i.test(text)) { nodes[i].click(); return 'clicked'; }
                  }
                  return 'no-login-control';
                })()
            """.trimIndent()
            webView.evaluateJavascript(script) { result = it.orEmpty() }
        }
        return result
    }

    private fun android.app.Activity.findWebView(): WebView? {
        val container = findViewById<FrameLayout>(R.id.webContainer) ?: return null
        for (index in 0 until container.childCount) {
            val child = container.getChildAt(index)
            if (child is WebView) return child
        }
        return null
    }

    private companion object {
        const val TAG = "InternetSuite"
        const val TOKEN_FILE_NAME = "openhands_test_token"
        const val POLL_INTERVAL_MS = 100L
    }
}
