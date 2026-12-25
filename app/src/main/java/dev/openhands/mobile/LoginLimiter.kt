package dev.openhands.mobile

/**
 * Slows down repeated token guesses: after [maxAttempts] failures inside [windowMillis]
 * the login form is locked for [lockoutMillis].
 */
class LoginLimiter(
    private val maxAttempts: Int = 5,
    private val windowMillis: Long = 60_000L,
    private val lockoutMillis: Long = 60_000L,
) {
    private val failures = ArrayDeque<Long>()
    private var lockedUntil = 0L

    fun isLocked(now: Long): Boolean = now < lockedUntil

    fun remainingLockMillis(now: Long): Long = (lockedUntil - now).coerceAtLeast(0L)

    fun onFailure(now: Long) {
        prune(now)
        failures.addLast(now)
        if (failures.size >= maxAttempts) {
            failures.clear()
            lockedUntil = now + lockoutMillis
        }
    }

    fun onSuccess() {
        failures.clear()
        lockedUntil = 0L
    }

    private fun prune(now: Long) {
        while (failures.isNotEmpty() && now - failures.first() > windowMillis) {
            failures.removeFirst()
        }
    }
}
