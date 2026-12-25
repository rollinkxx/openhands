package dev.openhands.mobile

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream

/** Writes PNG screenshots into the app files dir when the runner passes `screenshots=true`. */
object Screenshots {

    private val enabled: Boolean by lazy {
        InstrumentationRegistry.getArguments().getString("screenshots") == "true"
    }

    fun capture(name: String): File? {
        if (!enabled) return null
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return null
        val dir = File(instrumentation.targetContext.filesDir, DIR).apply { mkdirs() }
        val file = File(dir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    const val DIR = "screenshots"
}
