package dev.openhands.mobile

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ProgressBar

/**
 * Pull-to-refresh without a dependency: drags the content down while the page is at the top and
 * calls [onRefresh] once the drag passes the trigger distance.
 *
 * A pull only starts in the header area (the top 30% of the view) and only when the gesture is
 * vertical, so scrolling a conversation from the middle never refreshes it. The page decides
 * whether it is at the top, because the site scrolls inside page containers and the WebView's own
 * scroll position stays 0 while a conversation is scrolled. Until [scrollProbe] answers "at the
 * top", the gesture belongs to the page.
 */
class PullToRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var onRefresh: (() -> Unit)? = null

    /** Asks the page whether the element under the finger can still scroll up. */
    var scrollProbe: ((x: Float, y: Float, onResult: (ScrollProbe) -> Unit) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxDrag = 144f * resources.displayMetrics.density
    private val trigger = 96f * resources.displayMetrics.density

    private val indicator = ProgressBar(context).apply {
        isIndeterminate = true
        visibility = GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private var startX = 0f
    private var startY = 0f
    private var headerStart = false
    private var dragging = false
    private var dragDistance = 0f
    private var refreshing = false
    private var probe = ScrollProbe.FAILED
    private var probeStarted = false
    private var probeGeneration = 0

    init {
        addView(
            indicator,
            LayoutParams(dp(32), dp(32)).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            },
        )
    }

    /** The Android side of the question: the WebView itself, or any view inside it. */
    private fun viewTreeCanScrollUp(): Boolean {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== indicator && viewTreeCanScrollUp(child)) return true
        }
        return false
    }

    private fun viewTreeCanScrollUp(view: View): Boolean {
        if (view.canScrollVertically(-1)) return true
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                if (viewTreeCanScrollUp(view.getChildAt(index))) return true
            }
        }
        return false
    }

    private fun startProbe(x: Float, y: Float) {
        val generation = ++probeGeneration
        val provider = scrollProbe
        if (provider == null) {
            probe = ScrollProbe.FAILED
            return
        }
        probe = ScrollProbe.PENDING
        provider(x, y) { result ->
            // A late answer from an earlier gesture must not decide this one.
            if (generation == probeGeneration) probe = result
        }
    }

    private fun content(): View? {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== indicator) return child
        }
        return null
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (refreshing) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                headerStart = PullDecision.startsInHeader(event.y, height)
                dragging = false
                probeStarted = false
                // A stale answer from the previous gesture must not decide this one.
                probe = ScrollProbe.PENDING
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - startY
                val dx = event.x - startX
                val vertical = PullDecision.isVerticalPull(dy, dx)
                // A tap must not run JavaScript: the probe only starts once the finger has moved
                // past the touch slop as a vertical pull that began in the header area.
                if (!probeStarted && headerStart && vertical && dy > touchSlop.toFloat()) {
                    probeStarted = true
                    startProbe(event.x, event.y)
                }
                val intercept = PullDecision.shouldIntercept(
                    probe = probe,
                    webViewCanScrollUp = viewTreeCanScrollUp(),
                    dragDistance = dy,
                    touchSlop = touchSlop.toFloat(),
                    startsInHeader = headerStart,
                    vertical = vertical,
                )
                if (intercept) {
                    dragging = true
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                probeStarted = false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                dragDistance = (event.y - startY - touchSlop).coerceIn(0f, maxDrag)
                content()?.translationY = dragDistance * 0.45f
                indicator.visibility = View.VISIBLE
                indicator.alpha = (dragDistance / trigger).coerceIn(0f, 1f)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                val shouldRefresh = PullDecision.shouldRefresh(dragDistance, trigger, refreshing)
                dragDistance = 0f
                dragging = false
                if (shouldRefresh) startRefresh() else reset()
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun startRefresh() {
        refreshing = true
        indicator.visibility = View.VISIBLE
        indicator.alpha = 1f
        content()?.animate()?.translationY(dp(24).toFloat())?.setDuration(160L)?.start()
        onRefresh?.invoke()
    }

    /**
     * Runs the refresh path without a touch gesture. Instrumentation tests use it to prove the
     * reload wiring separately from the gesture that triggers it.
     */
    fun requestReloadForTest() {
        startRefresh()
    }

    /** Called by the activity once the page finished loading. */
    fun finishRefresh() {
        if (!refreshing) return
        refreshing = false
        reset()
    }

    private fun reset() {
        indicator.visibility = GONE
        indicator.alpha = 0f
        content()?.animate()?.translationY(0f)?.setDuration(160L)?.start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
