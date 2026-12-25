package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The header title scrolls when it does not fit, and stays still for a user who turned animations
 * off. The emulator runs with animations disabled, so each test sets the scale it needs.
 *
 * A marquee layout is built with a very wide width, so `Layout.getEllipsisCount` is always 0 and
 * `View.getScrollX` never moves: TextView scrolls by translating the canvas. The overflow is
 * therefore asserted the way TextView itself decides it (`getLineWidth(0)` against the view width),
 * and the motion is proven by comparing the pixels of the title area between frames.
 */
@RunWith(AndroidJUnit4::class)
class HeaderMarqueeTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null
    private var originalScale = "1"

    @Before
    fun setUp() {
        AppStatus.reset()
        originalScale = shell("settings get global animator_duration_scale").ifEmpty { "1" }
    }

    @After
    fun tearDown() {
        server?.close()
        AppStatus.reset()
        shell("settings put global animator_duration_scale $originalScale")
    }

    @Test
    fun longTitleIsSetUpToMarquee() {
        setAnimations(enabled = true)
        launch(LONG_TITLE).use { scenario ->
            scenario.awaitTitleLaidOut()
            val state = scenario.titleState()
            Log.i(TAG, "marquee state: $state")
            assertEquals(TextUtils.TruncateAt.MARQUEE, state.ellipsize)
            assertEquals(-1, state.repeatLimit)
            assertTrue("the title view must be selected for the marquee to run", state.selected)
            assertTrue("the title must be wider than its view: $state", state.overflows)
        }
    }

    @Test
    fun titleActuallyScrolls() {
        setAnimations(enabled = true)
        launch(LONG_TITLE).use { scenario ->
            scenario.awaitTitleLaidOut()
            val scrolls = ArrayList<Int>()
            val frames = ArrayList<IntArray>()
            repeat(SAMPLE_COUNT) { index ->
                scrolls += scenario.scrollX()
                frames += scenario.titlePixels()
                if (index < SAMPLE_COUNT - 1) Thread.sleep(SAMPLE_GAP_MS)
            }
            val moved = frames.indices.any { !frames[it].contentEquals(frames[0]) }
            Log.i(TAG, "scrollX samples: $scrolls; title pixels moved=$moved")
            assertTrue("the title area never changed between frames", moved)
        }
    }

    @Test
    fun animationsOffKeepsTheTitleStill() {
        setAnimations(enabled = false)
        launch(LONG_TITLE).use { scenario ->
            scenario.awaitTitleLaidOut()
            val state = scenario.titleState()
            Log.i(TAG, "animations off state: $state")
            assertEquals(TextUtils.TruncateAt.END, state.ellipsize)
            assertFalse("a still title must not be selected", state.selected)
            val firstScroll = scenario.scrollX()
            val firstPixels = scenario.titlePixels()
            Thread.sleep(SAMPLE_GAP_MS)
            assertEquals("the title moved with animations off", firstScroll, scenario.scrollX())
            assertTrue(
                "the title area changed with animations off",
                firstPixels.contentEquals(scenario.titlePixels()),
            )
        }
    }

    private fun launch(title: String): ActivityScenario<MainActivity> {
        val fake = FakeServer().also {
            it.pageHtml = FakeServer.conversationPage(title = title, text = "Tampilan percakapan")
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        awaitCondition("fixture page was not loaded") { AppStatus.web == WebStatus.Loaded }
        awaitCondition("header never showed the conversation name") {
            var text = ""
            scenario.onActivity { text = it.findViewById<TextView>(R.id.toolbarTitle).text.toString() }
            text == ConversationTitle.truncate(title)
        }
        return scenario
    }

    /** Waits for the bar to be visible and the title width to stop changing. */
    private fun ActivityScenario<MainActivity>.awaitTitleLaidOut() {
        var previousWidth = -1
        awaitCondition("the title view was never laid out") {
            var width = 0
            var visible = false
            onActivity { activity ->
                width = activity.findViewById<TextView>(R.id.toolbarTitle).width
                visible = activity.findViewById<View>(R.id.topBar).visibility == View.VISIBLE
            }
            val settled = visible && width > 0 && width == previousWidth
            previousWidth = width
            settled
        }
    }

    private data class TitleState(
        val text: String,
        val ellipsize: TextUtils.TruncateAt?,
        val repeatLimit: Int,
        val selected: Boolean,
        val ellipsisCount: Int,
        val lineWidth: Float,
        val viewWidth: Int,
        val scrollX: Int,
    ) {
        /** The same comparison TextView uses to decide whether a marquee can run. */
        val overflows: Boolean get() = lineWidth > viewWidth
    }

    private fun ActivityScenario<MainActivity>.titleState(): TitleState {
        var state: TitleState? = null
        onActivity { activity ->
            val view = activity.findViewById<TextView>(R.id.toolbarTitle)
            val layout = view.layout
            state = TitleState(
                text = view.text.toString(),
                ellipsize = view.ellipsize,
                repeatLimit = view.marqueeRepeatLimit,
                selected = view.isSelected,
                ellipsisCount = layout?.getEllipsisCount(0) ?: -1,
                lineWidth = layout?.getLineWidth(0) ?: -1f,
                viewWidth = view.width - view.compoundPaddingLeft - view.compoundPaddingRight,
                scrollX = view.scrollX,
            )
        }
        return state ?: error("the activity was gone before the title could be read")
    }

    private fun ActivityScenario<MainActivity>.scrollX(): Int {
        var value = 0
        onActivity { value = it.findViewById<TextView>(R.id.toolbarTitle).scrollX }
        return value
    }

    /** Pixels of the title view, so a moving title can be told from a still one. */
    private fun ActivityScenario<MainActivity>.titlePixels(): IntArray {
        var bounds = Rect()
        onActivity { activity ->
            val view = activity.findViewById<TextView>(R.id.toolbarTitle)
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            bounds = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: return IntArray(0)
        val pixels = ArrayList<Int>()
        var y = bounds.top
        while (y < bounds.bottom) {
            var x = bounds.left
            while (x < bounds.right) {
                pixels.add(shot.getPixel(x, y))
                x += 3
            }
            y += 2
        }
        shot.recycle()
        return pixels.toIntArray()
    }

    private fun setAnimations(enabled: Boolean) {
        shell("settings put global animator_duration_scale ${if (enabled) 1 else 0}")
    }

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .use { it.readBytes().toString(Charsets.UTF_8) }
            .trim()
    }

    private fun awaitCondition(reason: String, timeoutMs: Long = 15_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }

    private companion object {
        const val TAG = "OpenHandsWebDiag"
        const val SAMPLE_GAP_MS = 600L
        const val SAMPLE_COUNT = 3
        const val LONG_TITLE = "Perbaiki pemilih berkas yang mengembalikan banyak berkas sekaligus"
    }
}
