package dev.openhands.mobile

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * Warms DNS and TLS for the web app on a background thread, so the first WebView request does
 * not pay for the handshake. Failures are expected offline and are only logged.
 */
object Preconnect {

    fun warmUp(url: String) {
        Thread({
            val started = android.os.SystemClock.uptimeMillis()
            runCatching {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.requestMethod = "HEAD"
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Connection", "close")
                connection.responseCode
                connection.disconnect()
            }.onFailure { Log.i(TAG, "preconnect failed: ${it.javaClass.simpleName}") }
            Log.i(TAG, "preconnect finished in ${android.os.SystemClock.uptimeMillis() - started}ms")
        }, "preconnect").apply { isDaemon = true }.start()
    }

    private const val TAG = "OpenHandsStartup"
    private const val TIMEOUT_MS = 4000
}
