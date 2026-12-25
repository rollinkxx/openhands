package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Walks the real view hierarchy and fails when a clickable icon has no label or a clickable
 * control is smaller than the 48dp touch target.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun everyClickableControlIsLabelledAndLargeEnough() {
        val fake = FakeServer().also { it.start() }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                scenario.awaitCondition("web screen was not reached") { AppStatus.screen == AppScreen.WEB }
                scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }

                val problems = mutableListOf<String>()
                scenario.onActivity { activity ->
                    collectProblems(activity.window.decorView, problems)
                }
                assertTrue("accessibility problems: $problems", problems.isEmpty())
            }
        } finally {
            fake.close()
        }
    }

    private fun collectProblems(view: View, problems: MutableList<String>) {
        // The WebView exposes the page's own accessibility tree; it is not an app control.
        if (view is android.webkit.WebView) return
        if (view.visibility == View.VISIBLE) {
            val clickable = view.isClickable
            if (clickable) {
                val label = view.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                    ?: (view as? android.widget.TextView)?.text?.toString()?.takeIf { it.isNotBlank() }
                if (label == null) {
                    problems += "${view.resourceEntryName()} has no text or contentDescription"
                }
                val minSize = (48 * view.resources.displayMetrics.density).toInt()
                if (view.width in 1 until minSize || view.height in 1 until minSize) {
                    problems += "${view.resourceEntryName()} is ${view.width}x${view.height}px, below 48dp"
                }
            }
            if (view is ImageView && view.isClickable && view.contentDescription.isNullOrBlank()) {
                problems += "${view.resourceEntryName()} is a clickable image without contentDescription"
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectProblems(view.getChildAt(index), problems)
            }
        }
    }

    private fun View.resourceEntryName(): String =
        if (id == View.NO_ID) javaClass.simpleName else resources.getResourceEntryName(id)

    private fun ActivityScenario<MainActivity>.awaitCondition(
        reason: String,
        timeoutMs: Long = 20_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }
}
