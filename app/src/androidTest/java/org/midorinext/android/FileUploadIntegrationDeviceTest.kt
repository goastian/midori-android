package org.midorinext.android

import android.content.ContentValues
import android.content.Intent
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.core.view.allViews
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mozilla.components.browser.state.action.TabListAction
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.midorinext.android.preferences.app.AppPreferences
import org.midorinext.android.preferences.app.ToolbarPosition

class FileUploadIntegrationDeviceTest {
    @get:Rule val testName = org.junit.rules.TestName()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as MidoriApplication
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newSingleThreadExecutor()
    private val gestures = Executors.newSingleThreadExecutor()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var browserActivity: MainActivity
    private lateinit var preferences: AppPreferences
    private var originalSelection: String? = null
    private var capturedProfile = false
    private var onboarding = false
    private var fixtureId: String? = null
    private var loadedSession: Any? = null
    private val media = mutableListOf<Uri>()
    private val legacyDocuments = mutableListOf<String>()
    private val prefix = "midori-upload-${SystemClock.elapsedRealtime()}"
    private val png = ByteArrayOutputStream().use { output ->
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.GREEN)
            compress(Bitmap.CompressFormat.PNG, 100, output)
            recycle()
        }
        output.toByteArray()
    }

    @Before fun prepare(): Unit = runBlocking {
        check(BuildConfig.DEBUG)
        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        executor.submit {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val reader = socket.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) { }
                        val body = """
                            <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
                            <title>Upload ready</title>
                            <style>body{margin:0;font:16px sans-serif}label{position:fixed;inset:0;display:flex;align-items:center;justify-content:center}pre{position:relative;pointer-events:none;white-space:pre-wrap}</style>
                            <input id="upload" type="file" hidden ${if (testName.methodName.startsWith("multiple")) "multiple" else ""} ${if (testName.methodName.startsWith("imageInput")) "accept='image/*'" else ""}>
                            <label for="upload">Choose an attachment</label>
                            <pre id="result">No files</pre>
                            <script>
                            for(const input of document.querySelectorAll('input')) input.onchange=async()=>{
                                const files=await Promise.all(Array.from(input.files,async file=>{
                                    const bytes=new Uint8Array(await file.arrayBuffer());
                                    return file.name+':'+file.size+':'+bytes.length+':'+Array.from(bytes.slice(0,8)).join(',');
                                }));
                                document.getElementById('result').textContent=files.join('|');
                                document.title='Uploaded '+files.join('|');
                            };
                            </script>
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
        onboarding = shared.getBoolean(app.getString(R.string.pref_key_show_onboarding), true)
        shared.edit().putBoolean(app.getString(R.string.pref_key_show_onboarding), false).commit()
        app.appPreferencesRepository.get().apply {
            updateToolbarPosition(ToolbarPosition.TOP)
            updateHideToolbarOnScroll(false)
            updateCloseTabsOnExit(false)
        }
        instrumentation.runOnMainSync { app.initializeBrowser("file_upload_test") }
        waitUntil(30_000) { app.store.get().state.restoreComplete }
        originalSelection = app.store.get().state.selectedTabId
        capturedProfile = true
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitNode { it.contentDescription?.toString() == app.getString(R.string.nav_menu) }
        instrumentation.waitForIdleSync()
        scenario.onActivity { activity ->
            browserActivity = activity
            activity.startActivity(Intent(activity, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                action = Intent.ACTION_VIEW
                data = Uri.parse("http://127.0.0.1:${server.localPort}/upload")
            })
        }
        waitUntil(10_000) {
            app.store.get().state.tabs.find { it.content.url == "http://127.0.0.1:${server.localPort}/upload" }
                ?.also { fixtureId = it.id } != null
        }
        app.store.get().dispatch(mozilla.components.browser.state.action.EngineAction.CreateEngineSessionAction(checkNotNull(fixtureId)))
        try {
            waitUntil(60_000) {
                app.store.get().state.tabs.find { it.content.url == "http://127.0.0.1:${server.localPort}/upload" }
                    ?.also { fixtureId = it.id }?.content?.title == "Upload ready"
            }
        } catch (failure: Throwable) {
            capture("setup")
            throw AssertionError("Upload fixture did not load; title=${tab()?.content?.title}; loading=${tab()?.content?.loading}; hasSession=${tab()?.engineState?.engineSession != null}; selected=${app.store.get().state.selectedTabId == fixtureId}", failure)
        }
        loadedSession = tab()?.engineState?.engineSession
        createDocument("$prefix.png", "image/png", png)
        createDocument("$prefix.txt", "text/plain", "Midori synthetic attachment".toByteArray())
    }

    @After fun restore(): Unit = runBlocking {
        try {
            if (capturedProfile) {
                if (instrumentation.uiAutomation.rootInActiveWindow?.packageName != app.packageName) shell("input keyevent KEYCODE_BACK")
                instrumentation.runOnMainSync {
                    originalSelection?.let { app.store.get().dispatch(TabListAction.SelectTabAction(it)) }
                    app.store.get().state.tabs.filter { it.content.url == "http://127.0.0.1:${server.localPort}/upload" }.forEach {
                        app.store.get().dispatch(TabListAction.RemoveTabAction(it.id))
                    }
                }
                waitUntil(10_000) { app.store.get().state.tabs.none { it.content.url == "http://127.0.0.1:${server.localPort}/upload" } }
                assertTrue(app.sessionStorage.get().save(app.store.get().state))
            }
            if (::scenario.isInitialized) scenario.close()
            if (::preferences.isInitialized) app.appPreferencesRepository.get().apply {
                updateToolbarPosition(preferences.toolbarPosition)
                updateHideToolbarOnScroll(preferences.hideToolbarOnScroll)
                updateCloseTabsOnExit(preferences.closeTabsOnExit)
            }
            PreferenceManager.getDefaultSharedPreferences(app).edit()
                .putBoolean(app.getString(R.string.pref_key_show_onboarding), onboarding).commit()
        } finally {
            media.forEach { app.contentResolver.delete(it, null, null) }
            legacyDocuments.forEach { shell("rm /sdcard/Download/$it") }
            server.close()
            executor.shutdownNow()
            gestures.shutdownNow()
        }
    }

    @Test fun selectedDocumentReachesGeckoWithItsActualBytes() {
        openPicker(multiple = false)
        selectDocument("$prefix.png")
        awaitUpload("$prefix.png:${png.size}:${png.size}:137,80,78,71,13,10,26,10")
        capture("single")
    }

    @Test fun cancellingTheNativePickerAllowsAnotherUpload() {
        openPicker(multiple = false)
        shell("input keyevent KEYCODE_BACK")
        waitUntil(10_000) { tab()?.content?.promptRequests?.isEmpty() == true }
        assertEquals("Upload ready", tab()?.content?.title)
        openPicker(multiple = false)
        selectDocument("$prefix.txt")
        awaitUpload("$prefix.txt:27:27:77,105,100,111,114,105,32,115")
        capture("cancel-retry")
    }

    @Test fun recreatingTheBrowserWhilePickerIsOpenPreservesTheUpload() {
        openPicker(multiple = false)
        val previousActivity = browserActivity
        instrumentation.runOnMainSync { previousActivity.recreate() }
        selectDocument("$prefix.png")
        awaitUpload("$prefix.png:${png.size}:${png.size}:137,80,78,71,13,10,26,10")
        waitUntil(30_000) {
            var recreated = false
            instrumentation.runOnMainSync {
                val monitor = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                recreated = listOf(
                    androidx.test.runner.lifecycle.Stage.CREATED, androidx.test.runner.lifecycle.Stage.STARTED,
                    androidx.test.runner.lifecycle.Stage.RESUMED, androidx.test.runner.lifecycle.Stage.PAUSED,
                    androidx.test.runner.lifecycle.Stage.STOPPED,
                ).any { stage -> monitor.getActivitiesInStage(stage).any { it is MainActivity && it !== previousActivity } }
            }
            recreated
        }
        awaitUpload("$prefix.png:${png.size}:${png.size}:137,80,78,71,13,10,26,10")
        capture("recreated")
    }

    @Test fun imageInputReachesGeckoWithItsActualBytes() {
        openPicker(multiple = false, image = true)
        selectDocument("$prefix.png")
        awaitUpload("$prefix.png:${png.size}:${png.size}:137,80,78,71,13,10,26,10")
        capture("image")
    }

    @Test fun multipleDocumentsReachGeckoWithTheirActualBytes() {
        openPicker(multiple = true)
        showDocumentList()
        if (findNode { it.text?.toString() == "$prefix.png" } == null ||
            findNode { it.text?.toString() == "$prefix.txt" } == null) openDownloads()
        waitUntil(20_000) {
            findNode { it.text?.toString() == "$prefix.png" } != null &&
                findNode { it.text?.toString() == "$prefix.txt" } != null
        }
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        val first = awaitNode { it.className?.toString() == "android.widget.TextView" && it.text?.toString() == "$prefix.png" }
        val bounds = Rect().also(first::getBoundsInScreen)
        press(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 900)
        awaitNode { it.viewIdResourceName?.endsWith("action_menu_select") == true ||
            it.contentDescription?.toString() in listOf("Open", "Select", "Abrir", "Seleccionar") ||
            it.text?.toString()?.uppercase(java.util.Locale.ROOT) in listOf("OPEN", "SELECT", "ABRIR", "SELECCIONAR") }
        tapNode { it.className?.toString() == "android.widget.TextView" && it.text?.toString() == "$prefix.txt" }
        tapNode {
            it.viewIdResourceName?.endsWith("action_menu_select") == true ||
                it.contentDescription?.toString() in listOf("Open", "Select", "Abrir", "Seleccionar") ||
                it.text?.toString()?.uppercase(java.util.Locale.ROOT) in listOf("OPEN", "SELECT", "ABRIR", "SELECCIONAR")
        }
        val expected = setOf("$prefix.png:${png.size}:${png.size}:137,80,78,71,13,10,26,10",
            "$prefix.txt:27:27:77,105,100,111,114,105,32,115")
        waitUntil(20_000) { tab()?.content?.title?.removePrefix("Uploaded ")?.split('|')?.toSet() == expected }
        assertTrue(tab()?.content?.promptRequests?.isEmpty() == true)
        capture("multiple")
    }

    private fun createDocument(name: String, type: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT < 29) {
            val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            shell("mkdir -p /sdcard/Download")
            shell("sh -c echo\${IFS}$encoded|base64\${IFS}-d>/sdcard/Download/$name")
            legacyDocuments += name
            shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/$name")
            return
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        media += uri
        app.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    private fun openPicker(multiple: Boolean, image: Boolean = false) {
        waitUntil(10_000) { scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED }
        instrumentation.waitForIdleSync()
        waitUntil(10_000) {
            var focused = false
            scenario.onActivity { focused = it.window.decorView.hasWindowFocus() }
            focused
        }
        val bounds = Rect()
        scenario.onActivity { activity ->
            val view = activity.window.decorView.allViews.first { it is mozilla.components.concept.engine.EngineView }
            assertTrue(view.getGlobalVisibleRect(bounds))
        }
        assertFalse(bounds.isEmpty)
        press(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        waitUntil(30_000) {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: instrumentation.uiAutomation.windows
                .firstOrNull { it.isActive || it.isFocused }?.root
            root?.packageName?.toString()?.let { it != app.packageName && it != "com.android.systemui" } == true &&
                tab()?.content?.promptRequests?.any { it is mozilla.components.concept.engine.prompt.PromptRequest.File } == true
        }
        val request = tab()?.content?.promptRequests?.filterIsInstance<mozilla.components.concept.engine.prompt.PromptRequest.File>()?.single()
        assertNotNull(request)
        assertEquals("The page must request the intended selection mode", multiple, request!!.isMultipleFilesSelection)
        if (image) assertTrue(request.mimeTypes.any { it.startsWith("image/") })
        val pickerPackage = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString().orEmpty()
        if (pickerPackage.contains("providers.media")) {
            tapNode { it.contentDescription?.toString() in listOf("More options", "Más opciones") }
            tapNode { it.text?.toString() in listOf("Browse…", "Browse...", "Browse", "Explorar…", "Explorar") }
        }
        val files = findNode { it.text?.toString() in listOf("Files", "Archivos") }
        if (files != null && instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()?.contains("documentsui") != true) tap(files)
        awaitNode { it.packageName?.toString()?.contains("documentsui") == true }
    }

    private fun selectDocument(name: String) {
        repeat(3) {
            if (tab()?.content?.title?.startsWith("Uploaded ") == true) return
            findDocument(name)
            tapNode { it.className?.toString() == "android.widget.TextView" && it.text?.toString() == name }
            try {
                waitUntil(10_000) {
                    if (tab()?.content?.title?.startsWith("Uploaded ") == true) return@waitUntil true
                    if (tab()?.content?.promptRequests?.isEmpty() == true) return@waitUntil true
                    val root = instrumentation.uiAutomation.rootInActiveWindow ?: instrumentation.uiAutomation.windows
                        .firstOrNull { window -> window.isActive || window.isFocused }?.root
                    root?.packageName?.toString()?.contains("documentsui") == false
                }
                return
            } catch (_: java.util.concurrent.TimeoutException) { }
        }
        capture("failure")
        throw AssertionError("Native DocumentsUI did not accept the tap on $name")
    }

    private fun openDownloads() {
        val roots = awaitNode { it.contentDescription?.toString() in listOf("Show roots", "Mostrar raíces", "Open navigation drawer") }
        if (!roots.performAction(AccessibilityNodeInfo.ACTION_CLICK)) tap(roots)
        tapNode { it.viewIdResourceName?.endsWith(":id/title") == true &&
            it.text?.toString() in listOf("Downloads", "Descargas") }
        waitUntil(5_000) { findNode { it.viewIdResourceName?.endsWith(":id/roots_list") == true } == null }
        showDocumentList()
    }

    private fun findDocument(name: String) {
        showDocumentList()
        val title: (AccessibilityNodeInfo) -> Boolean = {
            it.className?.toString() == "android.widget.TextView" &&
                it.viewIdResourceName?.endsWith(":id/title") == true &&
                it.text?.toString()?.startsWith(name) == true
        }
        if (findNode(title) != null) return
        val roots = awaitNode {
            title(it) || it.contentDescription?.toString() in listOf("Show roots", "Mostrar raíces", "Open navigation drawer") ||
                it.contentDescription?.toString() in listOf("Search", "Buscar")
        }
        if (title(roots)) return
        if (roots.contentDescription?.toString() in listOf("Show roots", "Mostrar raíces", "Open navigation drawer")) {
            openDownloads()
            if (findNode(title) != null) return
        }
        val search = findNode { it.viewIdResourceName?.endsWith("option_menu_search") == true || it.contentDescription?.toString() in listOf("Search", "Buscar") }
        if (search != null) {
            tap(search)
            val editor = awaitNode { it.isEditable }
            assertTrue(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name)
            }))
            shell("input keyevent KEYCODE_ENTER")
        }
        waitUntil(20_000) {
            showDocumentList()
            findNode(title) != null
        }
    }

    private fun showDocumentList() {
        findNode { it.isVisibleToUser && (it.viewIdResourceName?.endsWith(":id/option_menu_list") == true ||
            it.contentDescription?.toString() in listOf("List view", "List View", "Vista de lista")) }?.let {
            it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun awaitUpload(expected: String) {
        try {
            waitUntil(20_000) { tab()?.content?.title == "Uploaded $expected" }
        } catch (failure: Throwable) {
            capture("failure")
            throw AssertionError("Expected $expected; title=${tab()?.content?.title}; sessionChanged=${tab()?.engineState?.engineSession !== loadedSession}; prompts=${tab()?.content?.promptRequests?.map { it.javaClass.simpleName }}", failure)
        }
        assertTrue(tab()?.content?.promptRequests?.isEmpty() == true)
    }

    private fun waitUntil(timeoutMillis: Long, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (!condition()) {
            if (SystemClock.uptimeMillis() >= deadline) throw java.util.concurrent.TimeoutException("Condition not satisfied after $timeoutMillis ms")
            SystemClock.sleep(20)
        }
    }

    private fun tab() = app.store.get().state.tabs.find { it.id == fixtureId }
    private fun shell(command: String): String = instrumentation.uiAutomation.executeShellCommand(command).use {
        ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText()
    }
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && predicate(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { search(it)?.let { found -> return found } }
            return null
        }
        val roots = listOfNotNull(instrumentation.uiAutomation.rootInActiveWindow) +
            instrumentation.uiAutomation.windows.mapNotNull { it.root }
        return roots.firstNotNullOfOrNull(::search)
    }
    private fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        var found: AccessibilityNodeInfo? = null
        try {
            waitUntil(60_000) {
                found = findNode(predicate)
                found != null
            }
        } catch (failure: Throwable) {
            capture("failure")
            throw AssertionError("Native picker control unavailable on API ${Build.VERSION.SDK_INT}; window=${instrumentation.uiAutomation.rootInActiveWindow?.packageName}; prompts=${tab()?.content?.promptRequests?.map { it.javaClass.simpleName }}", failure)
        }
        return checkNotNull(found)
    }

    private fun tapNode(predicate: (AccessibilityNodeInfo) -> Boolean) = tap(awaitNode(predicate))
    private fun tap(node: AccessibilityNodeInfo) {
        val id = node.viewIdResourceName
        val text = node.text?.toString()
        val description = node.contentDescription?.toString()
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        val current = findNode { it.viewIdResourceName == id && it.text?.toString() == text &&
            it.contentDescription?.toString() == description } ?: return
        val bounds = Rect().also(current::getBoundsInScreen)
        assertFalse(bounds.isEmpty)
        File(app.cacheDir, "native-input.txt").appendText("$text $description $bounds enabled=${current.isEnabled}\n")
        press(bounds.centerX().toFloat(), bounds.centerY().toFloat())
    }
    private fun press(x: Float, y: Float, duration: Long = 40) {
        val gesture = gestures.submit {
            val downTime = SystemClock.uptimeMillis()
            val pointer = android.view.MotionEvent.PointerProperties().apply {
                id = 0
                toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
            }
            fun inject(action: Int) {
                val coordinates = android.view.MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = if (action == android.view.MotionEvent.ACTION_UP) 0f else 1f
                    size = 1f
                }
                val event = android.view.MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                    1, arrayOf(pointer), arrayOf(coordinates), 0, 0, 1f, 1f, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { check(instrumentation.uiAutomation.injectInputEvent(event, false)) }
                finally { event.recycle() }
            }
            inject(android.view.MotionEvent.ACTION_DOWN)
            SystemClock.sleep(duration)
            inject(android.view.MotionEvent.ACTION_UP)
        }
        waitUntil(10_000) { gesture.isDone }
        gesture.get()
    }
    private fun capture(name: String) {
        val nodes = mutableListOf<String>()
        fun describe(node: AccessibilityNodeInfo, depth: Int = 0) {
            nodes += "${" ".repeat(depth)}${node.className} id=${node.viewIdResourceName} text=${node.text} description=${node.contentDescription} visible=${node.isVisibleToUser}"
            for (index in 0 until node.childCount) node.getChild(index)?.let { describe(it, depth + 1) }
        }
        if (name in listOf("failure", "setup")) {
            instrumentation.uiAutomation.windows.mapNotNull { it.root }
                .filter { it.packageName?.toString() != app.packageName }.forEach { describe(it) }
        }
        File(app.cacheDir, "upload-api${Build.VERSION.SDK_INT}-$name.txt").writeText(nodes.joinToString("\n"))
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(app.cacheDir, "upload-api${Build.VERSION.SDK_INT}-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
