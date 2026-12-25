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
        assertEquals(NavDecision.EXTERNAL, UrlPolicy.decide("mailto:support@all-hands.dev"))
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
}
