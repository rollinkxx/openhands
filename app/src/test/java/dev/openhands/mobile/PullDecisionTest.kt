package dev.openhands.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullDecisionTest {

    private val slop = 8f
    private val trigger = 96f

    @Test
    fun interceptsOnlyWhenThePageProvedItIsAtTheTop() {
        assertTrue(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = false,
                dragDistance = 40f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptWhileTheProbeIsPending() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.PENDING,
                webViewCanScrollUp = false,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptWhenTheProbeFailed() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.FAILED,
                webViewCanScrollUp = false,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptWhenThePageCanScrollUp() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.CAN_SCROLL_UP,
                webViewCanScrollUp = false,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptWhenTheWebViewCanScrollUp() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = true,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptBelowTheTouchSlop() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = false,
                dragDistance = slop,
                touchSlop = slop,
                startsInHeader = true,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptWhenTheGestureStartedBelowTheHeader() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = false,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = false,
                vertical = true,
            ),
        )
    }

    @Test
    fun doesNotInterceptAHorizontalSwipe() {
        assertFalse(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = false,
                dragDistance = 400f,
                touchSlop = slop,
                startsInHeader = true,
                vertical = false,
            ),
        )
    }

    @Test
    fun headerAreaIsTheTopThirtyPercent() {
        val height = 1000
        assertTrue(PullDecision.startsInHeader(startY = 0f, viewHeight = height))
        assertTrue(PullDecision.startsInHeader(startY = 300f, viewHeight = height))
        assertFalse(PullDecision.startsInHeader(startY = 301f, viewHeight = height))
        assertFalse(PullDecision.startsInHeader(startY = 600f, viewHeight = height))
    }

    @Test
    fun headerAreaRejectsAnUnmeasuredView() {
        assertFalse(PullDecision.startsInHeader(startY = 0f, viewHeight = 0))
    }

    @Test
    fun aPullMustBeOneAndAHalfTimesMoreVerticalThanHorizontal() {
        assertTrue(PullDecision.isVerticalPull(dy = 150f, dx = 100f))
        assertFalse(PullDecision.isVerticalPull(dy = 150f, dx = 101f))
        assertTrue(PullDecision.isVerticalPull(dy = 150f, dx = -100f))
        assertFalse(PullDecision.isVerticalPull(dy = 10f, dx = 100f))
    }

    @Test
    fun refreshesAtTheTriggerDistance() {
        assertTrue(PullDecision.shouldRefresh(dragDistance = trigger, trigger = trigger, refreshing = false))
        assertFalse(PullDecision.shouldRefresh(dragDistance = trigger - 1f, trigger = trigger, refreshing = false))
    }

    @Test
    fun doesNotRefreshWhileAlreadyRefreshing() {
        assertFalse(PullDecision.shouldRefresh(dragDistance = trigger * 2, trigger = trigger, refreshing = true))
    }
}
