package dev.openhands.mobile

enum class AppScreen { SPLASH, WEB }

sealed interface WebStatus {
    data object Idle : WebStatus
    data object Loading : WebStatus
    data object Loaded : WebStatus
    data class Error(val code: Int, val description: String) : WebStatus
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

    /** Incremented on every main-frame load start, so tests can tell a retry from a stale error. */
    @Volatile
    var webLoadAttempts: Int = 0

    /** True once the renderer committed pixels for the current page (onPageCommitVisible). */
    @Volatile
    var webCommitVisible: Boolean = false

    @Volatile
    var webFinalUrl: String? = null

    @Volatile
    var webTitle: String? = null

    /** `document.body.innerText.length`, or -1 when the probe could not run. */
    @Volatile
    var webTextLength: Int = -1

    /** True once the file chooser answered, so a cancelled pick is not mistaken for a pending one. */
    @Volatile
    var fileChooserAnswered: Boolean = false

    /** URIs handed to the WebView file chooser callback; null when the user cancelled. */
    @Volatile
    var fileChooserUris: List<String>? = null

    fun reset() {
        screen = AppScreen.SPLASH
        web = WebStatus.Idle
        webLoadAttempts = 0
        webCommitVisible = false
        webFinalUrl = null
        webTitle = null
        webTextLength = -1
        fileChooserAnswered = false
        fileChooserUris = null
    }

    fun describe(): String =
        "screen=$screen web=$web loads=$webLoadAttempts commit=$webCommitVisible " +
            "url=$webFinalUrl title=$webTitle textLength=$webTextLength"
}
