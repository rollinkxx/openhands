package dev.openhands.mobile

enum class AppScreen { SPLASH, LOGIN, WEB }

sealed interface WebStatus {
    data object Idle : WebStatus
    data object Loading : WebStatus
    data object Loaded : WebStatus
    data class Error(val code: Int, val description: String) : WebStatus
}

sealed interface AuthStatus {
    data object Idle : AuthStatus
    data object Validating : AuthStatus
    data object Accepted : AuthStatus
    data class Rejected(val httpCode: Int?) : AuthStatus
    data object NetworkError : AuthStatus
}

/**
 * Observable app state for debug builds and instrumentation tests. Tests poll this instead of
 * guessing with sleeps, and failure messages report the state that was actually reached.
 */
object AppStatus {
    @Volatile
    var screen: AppScreen = AppScreen.SPLASH

    @Volatile
    var web: WebStatus = WebStatus.Idle

    @Volatile
    var auth: AuthStatus = AuthStatus.Idle

    /** Incremented on every main-frame load start, so tests can tell a retry from a stale error. */
    @Volatile
    var webLoadAttempts: Int = 0

    fun reset() {
        screen = AppScreen.SPLASH
        web = WebStatus.Idle
        auth = AuthStatus.Idle
        webLoadAttempts = 0
    }

    fun describe(): String = "screen=$screen auth=$auth web=$web loads=$webLoadAttempts"
}
