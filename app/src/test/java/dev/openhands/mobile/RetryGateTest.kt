package dev.openhands.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryGateTest {

    @Test
    fun networkReturnAfterAnErrorAllowsOneReload() {
        val gate = RetryGate()
        gate.onError()
        assertTrue(gate.onNetworkAvailable())
        assertFalse("a second callback must not reload again", gate.onNetworkAvailable())
    }

    @Test
    fun networkReturnWithoutAnErrorDoesNothing() {
        val gate = RetryGate()
        assertFalse(gate.onNetworkAvailable())
    }

    @Test
    fun aSuccessfulLoadRearmsTheGate() {
        val gate = RetryGate()
        gate.onError()
        assertTrue(gate.onNetworkAvailable())
        gate.onLoaded()
        gate.onError()
        assertTrue("a new error episode may retry once", gate.onNetworkAvailable())
    }
}
