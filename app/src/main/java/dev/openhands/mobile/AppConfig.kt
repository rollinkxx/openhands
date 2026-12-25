package dev.openhands.mobile

import android.content.Intent

data class Endpoints(val apiBase: String, val webUrl: String) {
    val meUrl: String get() = apiBase.trimEnd('/') + "/api/v1/users/me"
}

object AppConfig {
    const val ALLOWED_HOST_SUFFIX = "all-hands.dev"
    const val OFFICIAL_API = "https://app.all-hands.dev"
    const val OFFICIAL_WEB = "https://app.all-hands.dev/"

    const val EXTRA_API_BASE = "debug_api_base"
    const val EXTRA_WEB_URL = "debug_web_url"

    /** Loopback endpoints are honoured only in debug builds so tests can run a fake server. */
    fun resolve(intent: Intent?): Endpoints {
        if (BuildConfig.DEBUG) {
            val api = intent?.getStringExtra(EXTRA_API_BASE)
            val web = intent?.getStringExtra(EXTRA_WEB_URL)
            if (api != null && web != null && isLoopback(api) && isLoopback(web)) {
                return Endpoints(api, web)
            }
        }
        return Endpoints(OFFICIAL_API, OFFICIAL_WEB)
    }

    private fun isLoopback(url: String) =
        url.startsWith("http://127.0.0.1:") || url.startsWith("http://localhost:")
}
