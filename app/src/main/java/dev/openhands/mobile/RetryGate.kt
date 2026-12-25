package dev.openhands.mobile

/**
 * Allows one automatic reload per error episode. A network that flaps must not turn into a
 * reload loop, so the gate only opens again after a page has actually loaded.
 */
class RetryGate {

    private var errorSeen = false
    private var retryUsed = false

    fun onError() {
        errorSeen = true
    }

    /** @return true when the caller should reload now. */
    fun onNetworkAvailable(): Boolean {
        if (!errorSeen || retryUsed) return false
        retryUsed = true
        return true
    }

    fun onLoaded() {
        errorSeen = false
        retryUsed = false
    }
}
