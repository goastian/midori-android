package org.midorinext.android.ui.browser.mozaccompose

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

internal class ContextMenuTouchListener(private val state: ContextMenuGestureState) : View.OnTouchListener {
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        state.onTouchEvent(event, ViewConfiguration.get(view.context).scaledTouchSlop.toFloat())
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER && state.takeDragRestart()
        ) {
            // Gecko ends panning after a handled long press. Start a new pan from the held point.
            MotionEvent.obtain(event).also { cancel ->
                try {
                    cancel.action = MotionEvent.ACTION_CANCEL
                    view.onTouchEvent(cancel)
                } finally { cancel.recycle() }
            }
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            val pointer = MotionEvent.PointerProperties().apply { id = event.getPointerId(0); toolType = MotionEvent.TOOL_TYPE_FINGER }
            val coordinates = MotionEvent.PointerCoords().apply {
                x = state.startX; y = state.startY; pressure = event.pressure; size = event.size
            }
            val down = MotionEvent.obtain(event.downTime, event.eventTime, MotionEvent.ACTION_DOWN,
                1, arrayOf(pointer), arrayOf(coordinates), event.metaState, event.buttonState,
                event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, InputDevice.SOURCE_TOUCHSCREEN, event.flags)
            try {
                down.offsetLocation(-location[0].toFloat(), -location[1].toFloat())
                view.onTouchEvent(down)
            } finally { down.recycle() }
        }
        return false
    }
}
