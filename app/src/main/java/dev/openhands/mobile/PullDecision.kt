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

    /** A pull may only begin in the top 30% of the WebView, the header area. */
    const val HEADER_FRACTION = 0.30f

    /** A pull must be at least this much more vertical than horizontal. */
    const val VERTICAL_RATIO = 1.5f

    /** True when the gesture started inside the header area of a view [viewHeight] tall. */
    fun startsInHeader(startY: Float, viewHeight: Int): Boolean =
        viewHeight > 0 && startY >= 0f && startY <= viewHeight * HEADER_FRACTION

    /** True when the gesture is a downward pull, not a horizontal swipe. */
    fun isVerticalPull(dy: Float, dx: Float): Boolean =
        dy > kotlin.math.abs(dx) * VERTICAL_RATIO

    fun shouldIntercept(
        probe: ScrollProbe,
        webViewCanScrollUp: Boolean,
        dragDistance: Float,
        touchSlop: Float,
        startsInHeader: Boolean,
        vertical: Boolean,
    ): Boolean = startsInHeader &&
        vertical &&
        probe == ScrollProbe.AT_TOP &&
        !webViewCanScrollUp &&
        dragDistance > touchSlop

    fun shouldRefresh(dragDistance: Float, trigger: Float, refreshing: Boolean): Boolean =
        !refreshing && dragDistance >= trigger
}
