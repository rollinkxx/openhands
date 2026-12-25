package dev.openhands.mobile

/**
 * What the page probe reported about the element under the finger.
 *
 * [PENDING] and [FAILED] both mean "not proven to be at the top", so the gesture is left to the
 * page: a stuck scroll is worse than a refresh that has to go through the toolbar button.
 */
enum class ScrollProbe {
    PENDING,
    CAN_SCROLL_UP,
    AT_TOP,
    FAILED,
}

/**
 * Pure decision logic for pull-to-refresh, kept out of the view so it can be unit tested.
 *
 * The view tree alone is not enough: the site scrolls inside page containers, so the WebView's own
 * `scrollY` stays 0 while a conversation is scrolled. The page probe answers that question.
 */
object PullDecision {

    fun shouldIntercept(
        probe: ScrollProbe,
        webViewCanScrollUp: Boolean,
        dragDistance: Float,
        touchSlop: Float,
    ): Boolean = probe == ScrollProbe.AT_TOP &&
        !webViewCanScrollUp &&
        dragDistance > touchSlop

    fun shouldRefresh(dragDistance: Float, trigger: Float, refreshing: Boolean): Boolean =
        !refreshing && dragDistance >= trigger
}
