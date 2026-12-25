package dev.openhands.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class UrlPolicyTest {

    @Test
    fun allowsOfficialHostOverHttps() {
        assertEquals(NavDecision.INTERNAL, UrlPolicy.decide("https://app.all-hands.dev/"))
        assertEquals(NavDecision.INTERNAL, UrlPolicy.decide("https://all-hands.dev/docs"))
        assertEquals(NavDecision.INTERNAL, UrlPolicy.decide("https://api.all-hands.dev/v1/x"))
    }

    @Test
    fun sendsForeignHostsToBrowser() {
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("https://github.com/All-Hands-AI"))
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("https://evil.example/login"))
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("mailto:support@all-hands.dev"))
    }

    @Test
    fun keepsOauthLoginHostsInsideTheWebView() {
        assertEquals(
            NavDecision.INTERNAL,
            UrlPolicy.decide("https://github.com/login/oauth/authorize?client_id=abc&state=xyz"),
        )
        assertEquals(NavDecision.INTERNAL, UrlPolicy.decide("https://github.com/session"))
        assertEquals(
            NavDecision.INTERNAL,
            UrlPolicy.decide("https://accounts.google.com/o/oauth2/v2/auth?client_id=abc"),
        )
        assertEquals(
            NavDecision.INTERNAL,
            UrlPolicy.decide("https://accounts.google.com/v3/signin/identifier"),
        )
    }

    @Test
    fun blocksDowngradeAndLocalSchemes() {
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("http://app.all-hands.dev/"))
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("file:///data/data/dev.openhands.mobile/x"))
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("javascript:alert(1)"))
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("data:text/html,<h1>x</h1>"))
    }

    @Test
    fun blocksEmptyAndMalformed() {
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide(null))
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("  "))
        assertEquals(NavDecision.BLOCKED, UrlPolicy.decide("not a url"))
    }

    @Test
    fun treatsLookalikeHostAsExternal() {
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("https://app.all-hands.dev.evil.example/"))
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("https://all-hands.dev@evil.example/"))
    }

    @Test
    fun aboutBlankStaysInternal() {
        assertEquals(NavDecision.INTERNAL, UrlPolicy.decide("about:blank"))
    }

    @Test
    fun loopbackHttpIsOnlyAllowedWhenDebugAllowsIt() {
        assertEquals(
            NavDecision.INTERNAL,
            UrlPolicy.decide("http://127.0.0.1:8080/", allowLoopbackHttp = true),
        )
        assertEquals(
            NavDecision.INTERNAL,
            UrlPolicy.decide("http://localhost:8080/", allowLoopbackHttp = true),
        )
        assertEquals(
            NavDecision.BLOCKED,
            UrlPolicy.decide("http://127.0.0.1:8080/", allowLoopbackHttp = false),
        )
        assertEquals(
            NavDecision.BLOCKED,
            UrlPolicy.decide("http://evil.example/", allowLoopbackHttp = true),
        )
        assertEquals(
            NavDecision.BLOCKED,
            UrlPolicy.decide("http://app.all-hands.dev/", allowLoopbackHttp = true),
        )
    }
}
