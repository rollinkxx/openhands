package dev.openhands.mobile

import android.app.Application
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer

/**
 * Cold-start splits. Logged unconditionally so `adb logcat -s OpenHandsStartup:V` works on
 * release builds too (TimingLogger stays silent unless its tag is loggable at DEBUG).
 */
object Startup {
    private const val TAG = "OpenHandsStartup"

    private val start = SystemClock.uptimeMillis()
    private var firstFrameLogged = false

    fun mark(label: String) {
        Log.i(TAG, "${SystemClock.uptimeMillis() - start}ms $label")
    }

    fun markFirstFrame() {
        if (firstFrameLogged) return
        firstFrameLogged = true
        Choreographer.getInstance().postFrameCallback { mark("first frame") }
    }
}

class OpenHandsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Startup.mark("application.onCreate")
        // Off the main thread: the first WebView request then reuses the warm connection.
        Preconnect.warmUp(AppConfig.OFFICIAL_WEB)
    }
}
