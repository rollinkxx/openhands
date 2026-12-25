package dev.openhands.mobile

import android.app.Application
import android.util.TimingLogger
import android.os.SystemClock
import android.view.Choreographer

/** Emits cold-start splits to logcat under the OpenHandsStartup tag. */
object Startup {
    private val logger by lazy { TimingLogger("OpenHandsStartup", "cold start") }
    private val start = SystemClock.uptimeMillis()
    private var firstFrameLogged = false

    fun mark(label: String) {
        logger.addSplit(label)
    }

    fun markFirstFrame() {
        if (firstFrameLogged) return
        firstFrameLogged = true
        Choreographer.getInstance().postFrameCallback {
            logger.addSplit("first frame @${SystemClock.uptimeMillis() - start}ms")
            logger.dumpToLog()
        }
    }
}

class OpenHandsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Startup.mark("application.onCreate")
    }
}
