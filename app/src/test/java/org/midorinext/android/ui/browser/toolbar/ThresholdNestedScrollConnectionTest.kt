package org.midorinext.android.ui.browser.toolbar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Test

class ThresholdNestedScrollConnectionTest {

    @Test
    fun `observing a scroll never consumes the web content delta`() {
        val connection = ThresholdNestedScrollConnection(onScroll = {})
        val available = Offset(x = 14f, y = -120f)

        val consumed = connection.onPreScroll(available, NestedScrollSource.UserInput)

        assertEquals(Offset.Zero, consumed)
    }

    @Test
    fun `slow drags accumulate distance without repeating visibility updates`() {
        val directions = mutableListOf<Float>()
        val connection = ThresholdNestedScrollConnection(directions::add, 5, 4)
        repeat(100) { connection.onPreScroll(Offset(0f, -1f), NestedScrollSource.UserInput) }
        assertEquals(listOf(-1f), directions)
        repeat(25) { connection.onPreScroll(Offset(0f, 1f), NestedScrollSource.UserInput) }
        assertEquals(listOf(-1f, 1f), directions)
    }

    @Test
    fun `fling and horizontal gestures cannot change visibility`() {
        val directions = mutableListOf<Float>()
        val connection = ThresholdNestedScrollConnection(directions::add)
        repeat(20) {
            connection.onPreScroll(Offset(0f, 100f), NestedScrollSource.SideEffect)
            connection.onPreScroll(Offset(100f, 0f), NestedScrollSource.UserInput)
        }
        assertEquals(emptyList<Float>(), directions)
    }

    @Test
    fun `a new gesture can notify the same direction again`() {
        val directions = mutableListOf<Float>()
        val connection = ThresholdNestedScrollConnection(directions::add, 5, 4)
        connection.onPreScroll(Offset(0f, -30f), NestedScrollSource.UserInput)
        connection.resetGesture()
        connection.onPreScroll(Offset(0f, -30f), NestedScrollSource.UserInput)
        assertEquals(listOf(-1f, -1f), directions)
    }

    @Test
    fun `sustained vertical scroll still notifies the toolbar`() {
        val directions = mutableListOf<Float>()
        val connection = ThresholdNestedScrollConnection(
            onScroll = directions::add,
            scrollThreshold = 0,
            consecutiveThreshold = 1,
        )

        repeat(3) {
            connection.onPreScroll(Offset(x = 0f, y = -20f), NestedScrollSource.UserInput)
        }

        assertEquals(listOf(-1f), directions)
    }
}
