package org.midorinext.android.ui.browser.mozaccompose

import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class ContextMenuGestureState {
    var pressed by mutableStateOf(false)
        private set
    var suppressed by mutableStateOf(false)
        private set
    internal var startX = 0f
        private set
    internal var startY = 0f
        private set
    private var contextMenuRequested = false
    private var dragRestarted = false
    private var multiplePointers = false

    fun onTouchEvent(event: MotionEvent, touchSlop: Float) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                suppressed = false
                pressed = true
                contextMenuRequested = false
                dragRestarted = false
                multiplePointers = false
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (!pressed) return
                val offsetX = event.rawX - event.x
                val offsetY = event.rawY - event.y
                for (index in 0 until event.historySize) {
                    trackMovement(event.getHistoricalX(index) + offsetX, event.getHistoricalY(index) + offsetY, touchSlop)
                }
                trackMovement(event.rawX, event.rawY, touchSlop)
                if (event.actionMasked == MotionEvent.ACTION_UP) pressed = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                suppressed = true
                multiplePointers = true
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
    }

    fun cancel() {
        suppressed = true
        pressed = false
        contextMenuRequested = false
    }

    internal fun onContextMenuRequested() {
        if (pressed) contextMenuRequested = true
    }

    internal fun takeDragRestart(): Boolean {
        if (!pressed || !suppressed || !contextMenuRequested || dragRestarted || multiplePointers) return false
        dragRestarted = true
        return true
    }

    private fun trackMovement(x: Float, y: Float, touchSlop: Float) {
        val dx = x - startX
        val dy = y - startY
        if (dx * dx + dy * dy > touchSlop * touchSlop) suppressed = true
    }
}
