package org.midorinext.android.ui.browser.pullToRefresh

import androidx.compose.animation.core.Animatable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
interface CustomPullToRefreshState: PullToRefreshState {
    fun addOffset(offset: Float): Float
    fun resetOffset()
    fun animateOffset(offset: Float, duration: Int)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberPullToRefreshState(): CustomPullToRefreshState {
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 80.dp.toPx() }
    return remember(scope, threshold) {
        object : CustomPullToRefreshState {
            private var verticalOffset by mutableFloatStateOf(0f)
            private var animation: Job? = null
            override var isAnimating by mutableStateOf(false)
                private set
            override val distanceFraction get() = verticalOffset / threshold

            override fun addOffset(offset: Float): Float {
                animation?.cancel()
                isAnimating = false
                val previous = verticalOffset
                verticalOffset = (verticalOffset + offset).coerceIn(0f, threshold)
                return verticalOffset - previous
            }

            override fun resetOffset() {
                animation?.cancel()
                isAnimating = false
                verticalOffset = 0f
            }

            override fun animateOffset(offset: Float, duration: Int) {
                animation?.cancel()
                animation = scope.launch {
                    isAnimating = true
                    try {
                        Animatable(verticalOffset).animateTo(
                            offset, androidx.compose.animation.core.tween(duration)
                        ) { verticalOffset = value }
                    } finally {
                        isAnimating = false
                    }
                }
            }

            override suspend fun animateToHidden() { animateOffset(0f, 200) }
            override suspend fun animateToThreshold() { animateOffset(threshold, 200) }
            override suspend fun snapTo(targetValue: Float) {
                resetOffset()
                verticalOffset = targetValue.coerceIn(0f, 1f) * threshold
            }
        }
    }
}
