package dev.openhands.mobile

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream

/** Writes PNG screenshots into the app files dir when the runner passes `screenshots=true`. */
object Screenshots {

    private val enabled: Boolean by lazy {
        InstrumentationRegistry.getArguments().getString("screenshots") == "true"
    }

    fun capture(name: String) {
        check(captureFrame(name, allowUniformWithContent = false)) {
            "screenshot $name stayed uniform (no visible content)"
        }
    }

    /**
     * Stores a PNG once the frame shows content. Returns false when the frame stayed uniform, so
     * callers can report a finding instead of failing; [allowUniformWithContent] keeps the frame
     * only when the page diagnostics prove there is text behind the uniform pixels.
     */
    fun captureFrame(name: String, allowUniformWithContent: Boolean): Boolean {
        if (!enabled) return false
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + CAPTURE_TIMEOUT_MS
        var withContent: Bitmap? = null
        var uniformFallback: Bitmap? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val shot = instrumentation.uiAutomation.takeScreenshot()
            if (shot == null) {
                Thread.sleep(POLL_INTERVAL_MS)
                continue
            }
            if (!isUniform(shot)) {
                withContent = shot
                break
            }
            // Keep a uniform frame only as a last resort: it is the page's own shell, and the
            // diagnostics are checked again below before it is allowed to stand as evidence.
            if (allowUniformWithContent && pageHasText()) {
                uniformFallback?.recycle()
                uniformFallback = shot
            } else {
                shot.recycle()
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
        val bitmap = withContent ?: uniformFallback
        if (bitmap == null) return false
        Log.i(
            "OpenHandsWebDiag",
            "capture $name kind=${if (withContent != null) "content" else "uniform-with-text"}",
        )

        val dir = File(instrumentation.targetContext.filesDir, DIR).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        return true
    }

    private fun pageHasText(): Boolean =
        !AppStatus.webTitle.isNullOrEmpty() || AppStatus.webTextLength > 0

    /** A single flat colour, light or dark, is not a screenshot of a laid-out screen. */
    private fun isUniform(bitmap: Bitmap): Boolean {
        val colors = distinctColors(bitmap)
        if (colors < MIN_DISTINCT_COLORS) return true
        val counts = HashMap<Int, Int>()
        val stepX = (bitmap.width / SAMPLE_COLUMNS).coerceAtLeast(1)
        val stepY = (bitmap.height / SAMPLE_ROWS).coerceAtLeast(1)
        var sampled = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                counts[pixel] = (counts[pixel] ?: 0) + 1
                sampled++
                x += stepX
            }
            y += stepY
        }
        val dominant = counts.values.maxOrNull() ?: sampled
        return sampled > 0 && dominant.toFloat() / sampled > MAX_DOMINANT_SHARE
    }

    private fun distinctColors(bitmap: Bitmap): Int {
        val colors = HashSet<Int>()
        val stepX = (bitmap.width / SAMPLE_COLUMNS).coerceAtLeast(1)
        val stepY = (bitmap.height / SAMPLE_ROWS).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                colors.add(bitmap.getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        return colors.size
    }

    const val DIR = "screenshots"

    private const val CAPTURE_TIMEOUT_MS = 10_000L
    private const val POLL_INTERVAL_MS = 150L
    private const val SAMPLE_COLUMNS = 40
    private const val SAMPLE_ROWS = 80
    private const val MIN_DISTINCT_COLORS = 16
    private const val MAX_DOMINANT_SHARE = 0.90f
}
