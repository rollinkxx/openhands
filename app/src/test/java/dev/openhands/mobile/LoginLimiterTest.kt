package dev.openhands.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginLimiterTest {

    @Test
    fun locksAfterFiveFailuresInsideWindow() {
        val limiter = LoginLimiter(maxAttempts = 5, windowMillis = 60_000, lockoutMillis = 30_000)
        repeat(4) { limiter.onFailure(1_000L + it) }
        assertFalse(limiter.isLocked(2_000L))

        limiter.onFailure(5_000L)
        assertTrue(limiter.isLocked(5_001L))
        assertEquals(30_000L, limiter.remainingLockMillis(5_000L))
    }

    @Test
    fun lockExpires() {
        val limiter = LoginLimiter(maxAttempts = 2, windowMillis = 60_000, lockoutMillis = 10_000)
        limiter.onFailure(0L)
        limiter.onFailure(1L)
        assertTrue(limiter.isLocked(5_000L))
        assertFalse(limiter.isLocked(11_000L))
        assertEquals(0L, limiter.remainingLockMillis(20_000L))
    }

    @Test
    fun successResetsCounter() {
        val limiter = LoginLimiter(maxAttempts = 2, windowMillis = 60_000, lockoutMillis = 10_000)
        limiter.onFailure(0L)
        limiter.onSuccess()
        limiter.onFailure(1L)
        assertFalse(limiter.isLocked(2L))
    }

    @Test
    fun oldFailuresFallOutOfWindow() {
        val limiter = LoginLimiter(maxAttempts = 3, windowMillis = 1_000, lockoutMillis = 10_000)
        limiter.onFailure(0L)
        limiter.onFailure(100L)
        limiter.onFailure(5_000L)
        assertFalse(limiter.isLocked(5_001L))
    }
}
