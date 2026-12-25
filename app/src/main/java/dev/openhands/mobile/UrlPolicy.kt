package dev.openhands.mobile

enum class NavDecision { INTERNAL, EXTERNAL, BLOCKED }

object UrlPolicy {

    /**
     * Identity providers the site's login flow redirects to. They must stay inside the
     * WebView, otherwise the session cookies land in an external browser and login can
     * never complete.
     */
    private val identityHosts = setOf("github.com", "www.github.com", "accounts.google.com")

    private val oauthPathPrefixes = listOf("/login", "/session", "/oauth", "/signin", "/signup")

    /**
     * Loopback hosts used by the instrumented fake server. Plain http to them is only allowed in
     * debug builds; release builds never permit any http navigation.
     */
    private val loopbackHosts = setOf("127.0.0.1", "::1", "[::1]", "localhost")

    fun decide(
        rawUrl: String?,
        allowedHostSuffix: String = AppConfig.ALLOWED_HOST_SUFFIX,
        allowLoopbackHttp: Boolean = BuildConfig.DEBUG,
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
            "https" -> when {
                host == allowedHostSuffix || host.endsWith(".$allowedHostSuffix") -> NavDecision.INTERNAL
                host in identityHosts && isOauthPath(host, uri.path) -> NavDecision.INTERNAL
                else -> NavDecision.EXTERNAL
            }
            // Plain http would let the site be downgraded, so only the loopback fake server of
            // debug builds may use it.
            "http" -> if (allowLoopbackHttp && host in loopbackHosts) NavDecision.INTERNAL else NavDecision.BLOCKED
            else -> NavDecision.BLOCKED
        }
    }

    private fun isOauthPath(host: String, path: String?): Boolean {
        // The Google account picker keeps its state in paths like /o/oauth2/... and
        // /v3/signin/..., so it is allowed wholesale while GitHub is limited to login paths.
        if (host == "accounts.google.com") return true
        val normalized = path.orEmpty().lowercase()
        return oauthPathPrefixes.any { normalized.startsWith(it) }
    }
}
