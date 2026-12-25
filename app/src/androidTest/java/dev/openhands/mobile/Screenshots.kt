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

    /** Single frame, no stability wait: for screens that are animated or short lived. */
    fun captureNow(name: String) {
        if (!enabled) return
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: error("screenshot $name could not be taken")
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, DIR)
            .apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use {
            shot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        shot.recycle()
        Log.i("OpenHandsWebDiag", "capture $name kind=single-frame")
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
        var previousSignature: IntArray? = null
        var stable: Bitmap? = null
        var unstable: Bitmap? = null
        var uniformWithText: Bitmap? = null
        while (SystemClock.uptimeMillis() < deadline) {
            val shot = instrumentation.uiAutomation.takeScreenshot()
            if (shot == null) {
                Thread.sleep(POLL_INTERVAL_MS)
                continue
            }
            val signature = sampleSignature(shot)
            if (isUniform(shot)) {
                // The page's own shell, kept only as a last resort and only with text behind it.
                if (allowUniformWithContent && pageHasText()) {
                    uniformWithText?.recycle()
                    uniformWithText = shot
                } else {
                    shot.recycle()
                }
                previousSignature = null
                Thread.sleep(POLL_INTERVAL_MS)
                continue
            }
            if (previousSignature != null && previousSignature.contentEquals(signature)) {
                stable = shot
                break
            }
            // Still animating (a loading spinner, for example): keep the newest frame as evidence.
            unstable?.recycle()
            unstable = shot
            previousSignature = signature
            Thread.sleep(POLL_INTERVAL_MS)
        }
        // A stable frame is what a user sees once the page settles; anything else is reported.
        val bitmap = stable ?: uniformWithText
        if (bitmap == null) {
            unstable?.recycle()
            Log.w(
                "OpenHandsWebDiag",
                "capture $name found no settled frame (page text=${AppStatus.webTextLength})",
            )
            return false
        }
        if (stable == null) unstable?.recycle()
        Log.i("OpenHandsWebDiag", "capture $name kind=${if (stable != null) "stable" else "uniform-with-text"}")

        val dir = File(instrumentation.targetContext.filesDir, DIR).apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        return true
    }

    private fun sampleSignature(bitmap: Bitmap): IntArray {
        val stepX = (bitmap.width / SAMPLE_COLUMNS).coerceAtLeast(1)
        val stepY = (bitmap.height / SAMPLE_ROWS).coerceAtLeast(1)
        val pixels = ArrayList<Int>(SAMPLE_COLUMNS * SAMPLE_ROWS)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                pixels.add(bitmap.getPixel(x, y))
                x += stepX
            }
            y += stepY
        }
        return pixels.toIntArray()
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

    private const val CAPTURE_TIMEOUT_MS = 20_000L
    private const val POLL_INTERVAL_MS = 150L
    private const val SAMPLE_COLUMNS = 40
    private const val SAMPLE_ROWS = 80
    private const val MIN_DISTINCT_COLORS = 16
    private const val MAX_DOMINANT_SHARE = 0.90f
}
