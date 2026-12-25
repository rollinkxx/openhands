package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The header must follow the page surface, not the app theme. */
@RunWith(AndroidJUnit4::class)
class HeaderThemeTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null

    @Before
    fun setUp() {
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server?.close()
        AppStatus.reset()
    }

    @Test
    fun darkPageGivesADarkHeaderWithLightText() {
        val header = launchAndReadHeader(FakeServer.DARK_PAGE)
        assertTrue("header was not dark: ${header.header.r}", SurfacePalette.luminance(header.header) < 0.2)
        assertEquals("text should be white on a dark header", SurfacePalette.LIGHT_TEXT.toArgb(), header.text.toArgb())
        assertTrue("contrast ${header.contrast} is below 4.5", header.contrast >= 4.5)
    }

    @Test
    fun lightPageGivesALightHeaderWithDarkText() {
        val header = launchAndReadHeader(FakeServer.LIGHT_PAGE)
        assertTrue("header was not light: ${header.header.r}", SurfacePalette.luminance(header.header) > 0.8)
        assertEquals("text should be black on a light header", SurfacePalette.DARK_TEXT.toArgb(), header.text.toArgb())
        assertTrue("contrast ${header.contrast} is below 4.5", header.contrast >= 4.5)
    }

    private data class Header(val header: Rgb, val text: Rgb, val contrast: Double)

    private fun launchAndReadHeader(page: String): Header {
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
            scenario.awaitCondition("page did not load") { AppStatus.web == WebStatus.Loaded }
            scenario.awaitCondition("header colour was not applied") {
                scenario.headerColor() != null
            }
            val header = scenario.headerColor()
                ?: throw AssertionError("header colour was never applied")
            val text = scenario.textColor()
            val contrast = SurfacePalette.contrast(header, text)
            Log.i(
                "OpenHandsWebDiag",
                "header theme measured header=#${hex(header)} text=#${hex(text)} " +
                    "contrast=${(contrast * 100).toInt() / 100.0}",
            )
            return Header(header, text, contrast)
        }
    }

    private fun hex(color: Rgb): String = Integer.toHexString(color.toArgb() and 0xFFFFFF)

    private fun ActivityScenario<MainActivity>.headerColor(): Rgb? {
        var color: Rgb? = null
        onActivity { activity ->
            val drawable = activity.findViewById<View>(R.id.topBar).background
            if (drawable is ColorDrawable) {
                val argb = drawable.color
                color = Rgb((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
            }
        }
        return color
    }

    private fun ActivityScenario<MainActivity>.textColor(): Rgb {
        var color = 0
        onActivity { activity ->
            color = activity.findViewById<TextView>(R.id.toolbarReload).currentTextColor
        }
        return Rgb((color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF)
    }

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
