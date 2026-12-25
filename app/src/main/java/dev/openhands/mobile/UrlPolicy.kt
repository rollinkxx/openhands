package dev.openhands.mobile

enum class NavDecision { INTERNAL, EXTERNAL, BLOCKED }

object UrlPolicy {

    fun decide(
        rawUrl: String?,
        allowedHostSuffix: String = AppConfig.ALLOWED_HOST_SUFFIX,
    ): NavDecision {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty()) return NavDecision.BLOCKED
        if (url == "about:blank") return NavDecision.INTERNAL
        if (url.startsWith("data:")) return NavDecision.BLOCKED

        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return NavDecision.BLOCKED
        val scheme = uri.scheme?.lowercase() ?: return NavDecision.BLOCKED
        if (scheme in setOf("mailto", "tel", "sms")) return NavDecision.EXTERNAL
        val host = uri.host?.lowercase() ?: return NavDecision.BLOCKED

        return when (scheme) {
            "https" -> if (host == allowedHostSuffix || host.endsWith(".$allowedHostSuffix")) {
                NavDecision.INTERNAL
            } else {
                NavDecision.EXTERNAL
            }
            // Plain http would let the site be downgraded; hand it to the browser instead.
            "http" -> NavDecision.BLOCKED
            else -> NavDecision.BLOCKED
        }
    }
}
