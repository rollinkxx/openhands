package dev.openhands.mobile

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-network suite. The token is delivered out of band as a private file written with
 * `adb shell run-as` (see CI workflow) so it never appears in process arguments, logs or
 * test reports.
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
        targetContext.getSharedPreferences("openhands_auth", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }

    @After
    fun tearDown() {
        targetContext.getSharedPreferences("openhands_auth", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        tokenFile.delete()
    }

    @Test
    fun realTokenOpensSiteAndLoginStaysInsideWebView() {
        val value = token
        assumeTrue("token file $TOKEN_FILE_NAME tidak tersedia", value != null)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitUntil("login tidak muncul") { scenario.viewVisible(R.id.loginContainer) }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val activity = scenario.activityOrNull() ?: return@runOnMainSync
                activity.findViewById<android.widget.EditText>(R.id.tokenInput).setText(value)
                activity.findViewById<View>(R.id.loginButton).performClick()
            }
            waitUntil("WebView tidak muncul dengan token asli") {
                scenario.viewVisible(R.id.webContainer)
            }
            waitUntil("halaman situs tidak selesai dimuat", 60_000L) { scenario.pageSettled() }

            val startHost = scenario.currentHost()
            Log.i(TAG, "loaded host: $startHost")

            val probe = scenario.clickLoginButton()
            Log.i(TAG, "login button probe: $probe")

            SystemClock.sleep(8_000L)
            val finalHost = scenario.currentHost()
            val finalPath = scenario.currentPath()
            Log.i(TAG, "after login tap host=$finalHost path=$finalPath")

            assertTrue(
                "navigasi keluar dari host yang diizinkan: $finalHost",
                UrlPolicy.decide("https://$finalHost$finalPath") != NavDecision.EXTERNAL,
            )
        }
    }

    private fun ActivityScenario<MainActivity>.viewVisible(id: Int): Boolean {
        var visible = false
        onActivity { visible = it.findViewById<View>(id)?.visibility == View.VISIBLE }
        return visible
    }

    private fun ActivityScenario<MainActivity>.pageSettled(): Boolean {
        var settled = false
        onActivity { activity ->
            val webView = activity.findWebView()
            val progress = activity.findViewById<View>(R.id.webProgress)?.visibility == View.GONE
            settled = webView?.url != null && progress
        }
        return settled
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

    private fun ActivityScenario<MainActivity>.clickLoginButton(): String {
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
        SystemClock.sleep(1_000L)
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

    private fun ActivityScenario<MainActivity>.activityOrNull(): MainActivity? {
        var activity: MainActivity? = null
        onActivity { activity = it }
        return activity
    }

    private fun waitUntil(reason: String, timeoutMs: Long = 30_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        throw AssertionError("Timeout: $reason")
    }

    private companion object {
        const val TAG = "InternetSuite"
        const val TOKEN_FILE_NAME = "openhands_test_token"
    }
}
