package org.midorinext.android.ui.browser.toolbar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.math.sign


class ThresholdNestedScrollConnection(
    private val onScroll: (sign: Float) -> Unit,
    private val scrollThreshold: Int = 10,
    private val consecutiveThreshold: Int = 4
) : NestedScrollConnection {
    private var distance = 0f
    private var notifiedSign = 0f
    private var lastOffsetSign = 0f

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        val direction = available.y.sign
        if (direction != lastOffsetSign) {
            distance = 0f
            notifiedSign = 0f
        }
        distance += kotlin.math.abs(available.y)
        if (distance >= scrollThreshold * (consecutiveThreshold + 1) && notifiedSign != direction) {
            notifiedSign = direction
            onScroll(direction)
        }
        lastOffsetSign = direction

        // This connection only observes the gesture so the toolbar can react to its direction.
        // Consuming [available] here prevents GeckoView from receiving the scroll delta, which
        // makes pages appear frozen and forces the user to swipe repeatedly.
        return Offset.Zero
    }

    fun resetGesture() {
        distance = 0f
        lastOffsetSign = 0f
        notifiedSign = 0f
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        resetGesture()
        return Velocity.Zero
    }
}

@Composable
fun rememberThresholdNestedScrollConnection(
    onScroll: (sign: Float) -> Unit,
    scrollThreshold: Int = 10,
    consecutiveThreshold: Int = 4
) : ThresholdNestedScrollConnection {
    val currentOnScroll = rememberUpdatedState(onScroll)
    return remember(scrollThreshold, consecutiveThreshold) {
        ThresholdNestedScrollConnection({ sign -> currentOnScroll.value(sign) }, scrollThreshold, consecutiveThreshold)
    }
}
