package com.adshield.app.ui

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlin.math.abs

/**
 * SwipeRefreshLayout with a stricter vertical downward pull threshold (64dp + vertical-only cone)
 * and a scroll cooldown so active scrolls, flick-to-top momentum, direction reversals, inner drawers,
 * playlists, comments, or slanted drags never hijack into a page reload.
 */
class FokkSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minPullDistancePx = 116f * resources.displayMetrics.density
    private val scrollCooldownMs = 1100L
    @Volatile
    private var lastScrollChangeUptimeMs = 0L
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var gestureBlockedByAngle = false
    @Volatile
    private var gestureBlockedByScroll = false

    fun markPageScrolled() {
        lastScrollChangeUptimeMs = SystemClock.uptimeMillis()
        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
            gestureBlockedByScroll = true
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                downX = ev.x
                downY = ev.y
                gestureBlockedByAngle = false
                val coolingDown = (SystemClock.uptimeMillis() - lastScrollChangeUptimeMs) < scrollCooldownMs
                gestureBlockedByScroll = !isEnabled || canChildScrollUp() || isRefreshing || coolingDown
                if (gestureBlockedByScroll) {
                    return false
                }
                return super.onInterceptTouchEvent(ev)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                gestureBlockedByAngle = true
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                gestureBlockedByAngle = false
                gestureBlockedByScroll = false
                if (!isEnabled || canChildScrollUp() || isRefreshing) {
                    return false
                }
                return super.onInterceptTouchEvent(ev)
            }
        }

        if (!isEnabled || canChildScrollUp() || isRefreshing || gestureBlockedByScroll || gestureBlockedByAngle || ev.pointerCount > 1) {
            return false
        }

        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            val idx = ev.findPointerIndex(activePointerId)
            if (idx < 0) return false
            val x = ev.getX(idx)
            val y = ev.getY(idx)
            val dy = y - downY
            val dx = abs(x - downX)

            if (dy < -touchSlop) {
                gestureBlockedByScroll = true
                return false
            }
            if (dy <= 0f) return false
            if (dx > touchSlop && dy < dx * 2.2f) {
                gestureBlockedByAngle = true
                return false
            }
            if (dy < minPullDistancePx || dy <= dx * 2.2f) {
                return false
            }
            val coolingDownNow = (SystemClock.uptimeMillis() - lastScrollChangeUptimeMs) < scrollCooldownMs
            if (coolingDownNow || canChildScrollUp()) {
                gestureBlockedByScroll = true
                return false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }
}
