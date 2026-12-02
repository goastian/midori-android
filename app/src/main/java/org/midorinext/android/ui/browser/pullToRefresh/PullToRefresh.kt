package org.midorinext.android.ui.browser.pullToRefresh

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshBox(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: () -> Boolean = { true },
    content: @Composable BoxScope.() -> Unit
) {
    var pullToRefreshRunning by remember { mutableStateOf(false) }
    var gestureActive by remember { mutableStateOf(false) }
    val pullRefreshState = rememberPullToRefreshState()

    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val connection = remember(pullRefreshState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !gestureActive || !pullToRefreshRunning || available.y >= 0f) return Offset.Zero
                val consumed = pullRefreshState.addOffset(available.y)
                if (pullRefreshState.distanceFraction == 0f) pullToRefreshRunning = false
                return Offset(0f, consumed)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !gestureActive || available.y <= 0f || !currentEnabled()) return Offset.Zero
                pullRefreshState.addOffset(available.y)
                pullToRefreshRunning = true
                return Offset(0f, available.y)
            }

        }
    }
    Box(modifier.nestedScroll(connection).pointerInput(pullRefreshState) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            gestureActive = true
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) gestureActive = false
                } while (event.changes.any { it.pressed })
                if (gestureActive && pullToRefreshRunning && currentEnabled() && pullRefreshState.distanceFraction >= 1f) {
                    currentOnRefresh()
                }
            } finally {
                gestureActive = false
                pullToRefreshRunning = false
                pullRefreshState.animateOffset(0f, 200)
            }
        }
    }) {
        content()

        Box(modifier = Modifier
            .align(Alignment.TopCenter)
            .offset(y = (-5).dp),
        ) {
            PullToRefreshDefaults.Indicator(
                state = pullRefreshState,
                isRefreshing = pullToRefreshRunning,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
