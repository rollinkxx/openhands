package dev.openhands.mobile

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ProgressBar

/**
 * Pull-to-refresh without a dependency: drags the content down while the WebView is at the top
 * and calls [onRefresh] once the drag passes the trigger distance.
 */
class PullToRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var onRefresh: (() -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxDrag = 96f * resources.displayMetrics.density
    private val trigger = 64f * resources.displayMetrics.density

    private val indicator = ProgressBar(context).apply {
        isIndeterminate = true
        visibility = GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private var startY = 0f
    private var dragging = false
    private var dragDistance = 0f
    private var refreshing = false

    init {
        addView(
            indicator,
            LayoutParams(dp(32), dp(32)).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            },
        )
    }

    /** The drag only starts when nothing inside the content can scroll up any further. */
    private fun canScrollUp(): Boolean {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== indicator && canScrollUp(child)) return true
        }
        return false
    }

    private fun canScrollUp(view: View): Boolean {
        if (view.canScrollVertically(-1)) return true
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                if (canScrollUp(view.getChildAt(index))) return true
            }
        }
        return false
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
                startY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!canScrollUp() && event.y - startY > touchSlop) {
                    dragging = true
                    return true
                }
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
                val shouldRefresh = dragDistance >= trigger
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
