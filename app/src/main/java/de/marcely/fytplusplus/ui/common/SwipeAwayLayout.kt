package de.marcely.fytplusplus.ui.common

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lets the window it is the root of be swiped away: to the left, to the right or up. Let go too early, it
 * returns to its place. What is inside still gets taps.
 *
 * @param onMove where to put the window, in pixels from its place
 * @param onSwipedAway the window has left the screen
 */
@SuppressLint("ViewConstructor")
internal class SwipeAwayLayout(
    context: Context,
    private val onMove: (x: Int, y: Int) -> Unit,
    private val onSwipedAway: () -> Unit
) : FrameLayout(context) {
    private enum class Axis { HORIZONTAL, VERTICAL }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val flingSpeed = FLING_DP * resources.displayMetrics.density

    /** Set once the finger has moved far enough to be a swipe. */
    private var axis: Axis? = null
    private var downX = 0f
    private var downY = 0f
    private var offset = 0f
    private var lastMoveAt = 0L
    private var velocity: VelocityTracker? = null
    private var animator: Animator? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = track(event)

    @SuppressLint("ClickableViewAccessibility") // Not clickable itself; the content has a button for the same.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return true
    }

    /** @return whether this is a swipe, which is then no longer the content's business */
    private fun track(event: MotionEvent): Boolean {
        // The window moves with the finger, so only positions on the screen are of use.
        val dx = event.rawX - downX
        val dy = event.rawY - downY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Already on its way out.
                if (!isEnabled) return true
                animator?.cancel()
                axis = null
                downX = event.rawX
                downY = event.rawY
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
                addToVelocity(event)
            }
            MotionEvent.ACTION_MOVE -> if (isEnabled) {
                lastMoveAt = event.eventTime
                addToVelocity(event)
                if (axis == null && maxOf(abs(dx), abs(dy)) > slop) {
                    axis = if (abs(dx) >= abs(dy)) Axis.HORIZONTAL else Axis.VERTICAL
                }
                when (axis) {
                    Axis.HORIZONTAL -> moveTo(dx)
                    // It is at the top, there is no way down.
                    Axis.VERTICAL -> moveTo(dy.coerceAtMost(0f))
                    null -> Unit
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (axis != null && isEnabled) {
                    release(
                        isCancelled = event.actionMasked == MotionEvent.ACTION_CANCEL,
                        // A finger that is held still sends nothing, and the tracker doesn't notice that.
                        wasHeldStill = event.eventTime - lastMoveAt > HELD_STILL_MS
                    )
                }
                velocity?.recycle()
                velocity = null
            }
        }
        return axis != null
    }

    private fun addToVelocity(event: MotionEvent) {
        val onScreen = MotionEvent.obtain(event)
        onScreen.setLocation(event.rawX, event.rawY)
        velocity?.addMovement(onScreen)
        onScreen.recycle()
    }

    private fun release(isCancelled: Boolean, wasHeldStill: Boolean) {
        val isHorizontal = axis == Axis.HORIZONTAL
        val speed = velocity?.takeUnless { wasHeldStill }?.run {
            computeCurrentVelocity(1000)
            if (isHorizontal) xVelocity else yVelocity
        } ?: 0f
        val size = if (isHorizontal) width else height
        if (isCancelled || !isSwipedAway(offset, size, speed, flingSpeed)) {
            animateTo(0f) {}
            return
        }
        isEnabled = false
        // Far enough to be off the screen, wherever the window is.
        val distance = if (isHorizontal) resources.displayMetrics.widthPixels else 2 * height
        animateTo(if (offset < 0) -distance.toFloat() else distance.toFloat(), onSwipedAway)
    }

    private fun animateTo(target: Float, onEnd: () -> Unit) {
        animator = ValueAnimator.ofFloat(offset, target).apply {
            duration = ANIMATION_MS
            addUpdateListener { moveTo(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var isCancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    isCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!isCancelled) onEnd()
                }
            })
            start()
        }
    }

    private fun moveTo(offset: Float) {
        this.offset = offset
        if (axis == Axis.VERTICAL) onMove(0, offset.roundToInt()) else onMove(offset.roundToInt(), 0)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    companion object {
        private const val ANIMATION_MS = 200L
        private const val FLING_DP = 500
        private const val HELD_STILL_MS = 60L

        /**
         * A third of the way is enough, or a quick flick. One back to where it came from is a change of mind.
         *
         * @param speed in pixels per second, in the direction of [offset]'s axis
         */
        fun isSwipedAway(offset: Float, size: Int, speed: Float, flingSpeed: Float): Boolean {
            if (abs(speed) >= flingSpeed) return offset != 0f && (speed > 0) == (offset > 0)
            return abs(offset) > size / 3f
        }
    }
}
