package dev.openhands.mobile

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.hypot

/**
 * Tilts its content towards the finger to fake depth. Observes touches without
 * consuming them, so children keep working normally.
 */
class TiltFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val maxTilt = 10f
    private var downX = 0f
    private var downY = 0f

    init {
        cameraDistance = 12000f
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.x - downX) / (width.coerceAtLeast(1) / 2f)
                val dy = (event.y - downY) / (height.coerceAtLeast(1) / 2f)
                rotationY = (dx * maxTilt).coerceIn(-maxTilt, maxTilt)
                rotationX = (-dy * maxTilt).coerceIn(-maxTilt, maxTilt)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> settle()
        }
        return super.dispatchTouchEvent(event)
    }

    private fun settle() {
        animate().rotationX(0f).rotationY(0f).setDuration(280L).start()
    }

    /** Distance moved since down, used by the splash parallax. */
    fun parallaxFor(x: Float, y: Float): Float = hypot(x - width / 2f, y - height / 2f)
}
