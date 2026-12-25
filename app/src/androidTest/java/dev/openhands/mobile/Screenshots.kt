package dev.openhands.mobile

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream

/** Writes PNG screenshots into the app files dir when the runner passes `screenshots=true`. */
object Screenshots {

    private val enabled: Boolean by lazy {
        InstrumentationRegistry.getArguments().getString("screenshots") == "true"
    }

    /**
     * Waits for a frame that is not a flat background, because a WebView keeps its previous
     * surface for a frame or two after a load finishes, then stores it as PNG.
     */
    fun capture(name: String) {
        check(captureBestEffort(name)) { "screenshot $name stayed blank" }
    }

    /** Returns false when the frame never showed content, so callers can report instead of fail. */
    fun captureBestEffort(name: String): Boolean {
        if (!enabled) return false
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + CAPTURE_TIMEOUT_MS
        var bitmap: Bitmap? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val shot = instrumentation.uiAutomation.takeScreenshot()
            if (shot != null && distinctColors(shot) >= MIN_DISTINCT_COLORS) {
                bitmap = shot
                break
            }
            shot?.recycle()
            Thread.sleep(POLL_INTERVAL_MS)
        }
        val finalBitmap = bitmap ?: return false
        val dir = File(instrumentation.targetContext.filesDir, DIR).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use {
            finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        finalBitmap.recycle()
        return true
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
}
