package org.midorinext.android

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.view.allViews
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.concept.engine.EngineView
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.midorinext.android.preferences.app.AppPreferences
import org.midorinext.android.preferences.app.ToolbarPosition

@RunWith(AndroidJUnit4::class)
class ScrollGestureDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as MidoriApplication
    private val requests = AtomicInteger()
    private val contextMenus = AtomicInteger()
    private val linkClicks = AtomicInteger()
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newSingleThreadExecutor()
    private val gestures = Executors.newSingleThreadExecutor()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var preferences: AppPreferences
    private var fixtureId: String? = null
    private var originalSelection: String? = null
    private var onboarding = false

    @Before fun prepare(): Unit = runBlocking {
        check(BuildConfig.DEBUG)
        executor.submit {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val reader = socket.getInputStream().bufferedReader()
                        val request = reader.readLine().orEmpty()
                        while (!reader.readLine().isNullOrEmpty()) { }
                        if (request.contains("/scroll")) requests.incrementAndGet()
                        if (request.contains("/context")) contextMenus.incrementAndGet()
                        if (request.contains("/clicked")) linkClicks.incrementAndGet()
                        val body = """
                            <meta name="viewport" content="width=device-width, initial-scale=1">
                            <style>body{margin:0;height:12000px;background:linear-gradient(#e8f5e9,#1565c0)}
                            footer{position:fixed;bottom:0;background:white;width:100%;height:36px}</style>
                            <style>a{display:block;padding:8px;height:260px}img{width:100%;height:220px}</style>
                            <h1>Midori scroll fixture</h1>
                            ${(0..59).joinToString("") { "<a href='/clicked'><img src='data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSI0MDAiIGhlaWdodD0iMjAwIj48cmVjdCB3aWR0aD0iNDAwIiBoZWlnaHQ9IjIwMCIgZmlsbD0iIzQ2OGI1YSIvPjx0ZXh0IHg9IjMwIiB5PSIxMDAiIGZpbGw9IndoaXRlIiBmb250LXNpemU9IjI4Ij5MaW5rZWQgaW1hZ2U8L3RleHQ+PC9zdmc+'>Link $it</a>" } }
                            <footer>Fixed footer</footer>
                            <script>function report(){document.title='Scroll '+Math.round(scrollY)}
                            addEventListener('scroll',report);addEventListener('contextmenu',()=>fetch('/context'));report();</script>
                        """.trimIndent().toByteArray()
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(body)
                        }
                    }
                } catch (_: java.io.IOException) { }
            }
        }
        if (!app.diagnostics.get().consent.value.answered) app.diagnostics.get().setEnabled(false).join()
        preferences = app.appPreferencesRepository.get().flow.first()
        val shared = PreferenceManager.getDefaultSharedPreferences(app)
        val key = app.getString(R.string.pref_key_show_onboarding)
        onboarding = shared.getBoolean(key, true)
        shared.edit().putBoolean(key, false).commit()
        app.appPreferencesRepository.get().apply {
            updateHideToolbarOnScroll(true)
            updatePullToRefreshEnabled(true)
            updateCloseTabsOnExit(false)
        }
        instrumentation.runOnMainSync { app.initializeBrowser("scroll_test") }
        compose.waitUntil(30_000) { app.store.get().state.restoreComplete }
        originalSelection = app.store.get().state.selectedTabId
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(60_000) {
            compose.onAllNodesWithContentDescription(app.getString(R.string.nav_menu)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        scenario.onActivity { activity ->
            activity.startActivity(Intent(activity, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                action = Intent.ACTION_VIEW
                data = Uri.parse("http://127.0.0.1:${server.localPort}/scroll")
            })
        }
        compose.waitUntil(60_000) {
            app.store.get().state.tabs.find { it.content.url == "http://127.0.0.1:${server.localPort}/scroll" }
                ?.also { fixtureId = it.id }?.content?.title == "Scroll 0"
        }
        val rendered = java.util.concurrent.atomic.AtomicBoolean()
        scenario.onActivity { activity ->
            val view = activity.window.decorView.allViews.first { it is EngineView } as EngineView
            view.captureThumbnail { bitmap ->
                if (bitmap != null) {
                    File(app.cacheDir, "scroll-renderer.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                    rendered.set(true)
                }
            }
        }
        compose.waitUntil(20_000) { rendered.get() }
    }

    @After fun restore(): Unit = runBlocking {
        try {
            if (::scenario.isInitialized) {
                instrumentation.runOnMainSync {
                    originalSelection?.let { app.store.get().dispatch(TabListAction.SelectTabAction(it)) }
                    fixtureId?.let { app.store.get().dispatch(TabListAction.RemoveTabAction(it)) }
                }
                compose.waitUntil(10_000) { app.store.get().state.tabs.none { it.id == fixtureId } }
                app.sessionStorage.get().save(app.store.get().state)
                scenario.close()
            }
            if (::preferences.isInitialized) app.appPreferencesRepository.get().apply {
                updateToolbarPosition(preferences.toolbarPosition)
                updateHideToolbarOnScroll(preferences.hideToolbarOnScroll)
                updatePullToRefreshEnabled(preferences.pullToRefreshEnabled)
                updateCloseTabsOnExit(preferences.closeTabsOnExit)
            }
            PreferenceManager.getDefaultSharedPreferences(app).edit()
                .putBoolean(app.getString(R.string.pref_key_show_onboarding), onboarding).commit()
        } finally { server.close(); executor.shutdownNow(); gestures.shutdownNow() }
    }

    @Test fun verticalDragsAndFlingsMoveContentAtBothToolbarPositionsWithoutReloading(): Unit = runBlocking {
        val results = mutableListOf<String>()
        for (position in listOf(ToolbarPosition.TOP, ToolbarPosition.BOTTOM)) {
            app.appPreferencesRepository.get().updateToolbarPosition(position)
            compose.waitForIdle()
            val beforeRequests = requests.get()
            val sizes = mutableSetOf<Pair<Int, Int>>()
            var engine: android.view.View? = null
            val listener = android.view.View.OnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> sizes += (r - l) to (b - t) }
            scenario.onActivity { activity ->
                engine = activity.window.decorView.allViews.first { it is EngineView }
                sizes += engine!!.width to engine!!.height
                engine!!.addOnLayoutChangeListener(listener)
            }
            try {
                repeat(3) { index ->
                    val before = awaitScrollSettled()
                    swipe(up = true, duration = if (index == 2) 120 else 700)
                    compose.waitUntil(10_000) { (scrollPosition() ?: 0) > before + 30 }
                    results += "$position upward $index: $before -> ${scrollPosition()}"
                }
                val before = awaitScrollSettled()
                swipe(up = false, duration = 700)
                results += "$position downward: $before -> ${scrollPosition()}"
                compose.waitUntil(10_000) { (scrollPosition() ?: Int.MAX_VALUE) < before - 30 }
                assertEquals("Scrolling within the page must not refresh it", beforeRequests, requests.get())
                assertEquals("Dragging linked images must not open a context menu", 0, contextMenus.get())
                assertEquals("Dragging linked images must not activate links", 0, linkClicks.get())
                scenario.onActivity { engine!!.removeOnLayoutChangeListener(listener) }
                assertEquals("Toolbar animation must keep renderer dimensions stable", 1, sizes.size)
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                File(app.cacheDir, "scroll-$position.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            } finally {
                results += "$position final position: ${scrollPosition()}"
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                File(app.cacheDir, "scroll-last.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                File(app.cacheDir, "scroll-gestures.txt").writeText(results.joinToString("\n"))
                scenario.onActivity { engine?.removeOnLayoutChangeListener(listener) }
            }
        }
        File(app.cacheDir, "scroll-gestures.txt").writeText(results.joinToString("\n"))
    }

    @Test fun pullToRefreshWorksAtTopAndRespectsDisabledPreference(): Unit = runBlocking {
        val before = requests.get()
        swipe(up = false, duration = 900)
        compose.waitUntil(10_000) { requests.get() > before }
        compose.waitUntil(10_000) { scrollPosition() == 0 }
        app.appPreferencesRepository.get().updatePullToRefreshEnabled(false)
        compose.waitForIdle()
        val after = requests.get()
        swipe(up = false, duration = 900)
        compose.waitForIdle()
        assertEquals("Disabled pull-to-refresh must leave the gesture to the page", after, requests.get())
    }

    @Test fun bookmarkSortMenuPersistsSelectionAndSupportsManualMoves(): Unit = runBlocking {
        val repository = org.midorinext.android.storage.bookmarks.BookmarksRepository(
            org.midorinext.android.storage.bookmarks.BookmarksDatabase.create(app), app
        )
        val folder = repository.addFolder(repository.root.guid, "Sort integration fixture").getOrThrow()
        try {
            repository.addItem(folder, "https://z.invalid", "Zulu fixture", 0u).getOrThrow()
            repository.addItem(folder, "https://a.invalid", "Alpha fixture", 1u).getOrThrow()
            repository.addItem(folder, "https://m.invalid", "Middle fixture", 2u).getOrThrow()
            compose.onNodeWithContentDescription(app.getString(R.string.nav_menu)).performClick()
            compose.onNodeWithTag("browser_menu_bookmarks").performClick()
            compose.onNodeWithText("Sort integration fixture").performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.bookmarks_sort)).performClick()
            val choices = listOf(
                R.string.bookmarks_sort_alphabetical, R.string.bookmarks_sort_newest,
                R.string.bookmarks_sort_oldest, R.string.bookmarks_sort_modified,
                R.string.bookmarks_sort_accessed, R.string.bookmarks_sort_custom
            )
            choices.forEach { compose.onNodeWithText(app.getString(it)).assertIsDisplayed() }
            compose.onNodeWithText(app.getString(R.string.bookmarks_sort_alphabetical)).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Alpha fixture").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(compose.onNodeWithText("Alpha fixture").fetchSemanticsNode().boundsInRoot.top <
                compose.onNodeWithText("Zulu fixture").fetchSemanticsNode().boundsInRoot.top)
            compose.onNodeWithText(app.getString(R.string.bookmarks_sort)).performClick()
            compose.onNodeWithText(app.getString(R.string.bookmarks_sort_custom)).performClick()
            compose.waitUntil(10_000) {
                compose.onNodeWithText("Zulu fixture").fetchSemanticsNode().boundsInRoot.top <
                    compose.onNodeWithText("Alpha fixture").fetchSemanticsNode().boundsInRoot.top
            }
            compose.onAllNodesWithContentDescription("more")[0].performClick()
            compose.onNodeWithText(app.getString(R.string.bookmarks_move_down)).performClick()
            compose.waitUntil(10_000) {
                compose.onNodeWithText("Alpha fixture").fetchSemanticsNode().boundsInRoot.top <
                    compose.onNodeWithText("Zulu fixture").fetchSemanticsNode().boundsInRoot.top
            }
            assertEquals(org.midorinext.android.preferences.app.BookmarkSortOrder.BOOKMARK_SORT_CUSTOM,
                app.appPreferencesRepository.get().flow.first().bookmarkSortOrder)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(app.cacheDir, "bookmark-sort-custom.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        } finally {
            repository.deleteNode(folder)
            app.appPreferencesRepository.get().updateBookmarkSortOrder(preferences.bookmarkSortOrder)
        }
    }

    @Test fun heldFingerCanContinueScrollingWithoutOpeningContextMenu(): Unit = runBlocking {
        val results = mutableListOf<String>()
        try {
            for (position in listOf(ToolbarPosition.TOP, ToolbarPosition.BOTTOM)) {
                app.appPreferencesRepository.get().updateToolbarPosition(position)
                compose.waitForIdle()
                swipe(up = true, duration = 700)
                val before = awaitScrollSettled()
                val beforeRequests = requests.get()
                swipe(up = true, duration = 900, holdBefore = 800)
                val after = awaitScrollSettled()
                results += "$position held drag: $before -> $after; hit=${app.store.get().state.selectedTabId?.let { id -> app.store.get().state.tabs.find { it.id == id }?.content?.hitResult }}"
                assertTrue("Holding then dragging must scroll: $before -> $after", after > before + 30)
                compose.onNodeWithTag("context_menu_sheet").assertDoesNotExist()
                assertNull(app.store.get().state.tabs.find { it.id == fixtureId }?.content?.hitResult)
                val pausedBefore = awaitScrollSettled()
                swipe(up = false, duration = 900, pauseDuring = 800)
                val pausedAfter = awaitScrollSettled()
                results += "$position paused drag: $pausedBefore -> $pausedAfter"
                assertTrue("Pausing a drag must allow it to continue", pausedAfter < pausedBefore - 30)
                assertEquals(beforeRequests, requests.get())
                assertEquals(0, linkClicks.get())
            }
        } finally {
            File(app.cacheDir, "context-menu-gestures.txt").writeText(results.joinToString("\n"))
        }
    }

    @Test fun longPressOpensBottomSheetAndCopyLinkKeepsThePageSelected() {
        swipe(up = true, duration = 0, holdBefore = 800)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("context_menu_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("context_menu_sheet").assertIsDisplayed()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(app.cacheDir, "context-menu-image.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        compose.onNodeWithTag("context_menu_copy_link").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("context_menu_sheet").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(fixtureId, app.store.get().state.selectedTabId)
        compose.waitUntil(5_000) {
            app.store.get().state.tabs.find { it.id == fixtureId }?.content?.hitResult == null
        }
        instrumentation.runOnMainSync {
            val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
            assertEquals("http://127.0.0.1:${server.localPort}/clicked", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        assertEquals(0, linkClicks.get())
    }

    private fun swipe(up: Boolean, duration: Int, holdBefore: Long = 0, pauseDuring: Long = 0) {
        var x = 0; var top = 0; var bottom = 0
        scenario.onActivity { activity ->
            val view = activity.window.decorView.allViews.first { it is EngineView }
            val location = IntArray(2); view.getLocationOnScreen(location)
            x = location[0] + view.width / 2
            top = location[1] + view.height / 4
            bottom = location[1] + view.height * 3 / 4
            File(app.cacheDir, "scroll-input.txt").appendText("${android.os.SystemClock.elapsedRealtime()} up=$up bounds=${location.toList()} ${view.width}x${view.height} focused=${view.hasWindowFocus()} visible=${view.isShown}\n")
        }
        val start = if (up) bottom else top
        val end = if (duration == 0) start else if (up) top else bottom
        val gesture = gestures.submit {
            val downTime = android.os.SystemClock.uptimeMillis()
            val pointer = android.view.MotionEvent.PointerProperties().apply {
                id = 0
                toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
            }
            var previousEvent = downTime
            var largestGap = 0L
            fun inject(action: Int, y: Float) {
                val now = android.os.SystemClock.uptimeMillis()
                largestGap = maxOf(largestGap, now - previousEvent)
                previousEvent = now
                val coordinates = android.view.MotionEvent.PointerCoords().apply {
                    this.x = x.toFloat()
                    this.y = y
                    pressure = if (action == android.view.MotionEvent.ACTION_UP) 0f else 1f
                    size = 1f
                }
                val event = android.view.MotionEvent.obtain(downTime, now, action,
                    1, arrayOf(pointer), arrayOf(coordinates), 0, 0, 1f, 1f, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { check(instrumentation.uiAutomation.injectInputEvent(event, false)) }
                finally { event.recycle() }
            }
            inject(android.view.MotionEvent.ACTION_DOWN, start.toFloat())
            android.os.SystemClock.sleep(holdBefore)
            previousEvent = android.os.SystemClock.uptimeMillis()
            val moveStart = previousEvent
            var paused = false
            while (android.os.SystemClock.uptimeMillis() - moveStart - (if (paused) pauseDuring else 0) < duration) {
                android.os.SystemClock.sleep(16)
                val elapsed = android.os.SystemClock.uptimeMillis() - moveStart - (if (paused) pauseDuring else 0)
                val fraction = (elapsed.toFloat() / duration).coerceAtMost(1f)
                inject(android.view.MotionEvent.ACTION_MOVE, start + (end - start) * fraction)
                if (!paused && fraction >= .5f && pauseDuring > 0) {
                    android.os.SystemClock.sleep(pauseDuring)
                    previousEvent = android.os.SystemClock.uptimeMillis()
                    paused = true
                }
            }
            inject(android.view.MotionEvent.ACTION_UP, end.toFloat())
            File(app.cacheDir, "scroll-input.txt").appendText("largest event gap=$largestGap ms\n")
            check(largestGap < android.view.ViewConfiguration.getLongPressTimeout()) {
                "Input injection stalled for $largestGap ms; this is not a valid drag"
            }
        }
        compose.waitUntil(10_000) { gesture.isDone }
        gesture.get()
    }

    private fun awaitScrollSettled(): Int {
        var last = scrollPosition()
        var changedAt = android.os.SystemClock.elapsedRealtime()
        compose.waitUntil(10_000) {
            val current = scrollPosition()
            val now = android.os.SystemClock.elapsedRealtime()
            if (current != last) { last = current; changedAt = now }
            current != null && now - changedAt >= 1_000
        }
        return last!!
    }

    private fun scrollPosition(): Int? = app.store.get().state.tabs.find { it.id == fixtureId }
        ?.content?.title?.removePrefix("Scroll ")?.toIntOrNull()
}
