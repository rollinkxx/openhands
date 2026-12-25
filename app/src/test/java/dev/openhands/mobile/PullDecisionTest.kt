package dev.openhands.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullDecisionTest {

    private val slop = 8f
    private val trigger = 64f

    @Test
    fun interceptsOnlyWhenThePageProvedItIsAtTheTop() {
        assertTrue(
            PullDecision.shouldIntercept(
                probe = ScrollProbe.AT_TOP,
                webViewCanScrollUp = false,
                dragDistance = 40f,
                touchSlop = slop,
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
            ),
        )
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
