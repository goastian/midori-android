package org.midorinext.android.ui.browser.mozaccompose.prompts.input

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import mozilla.components.concept.engine.prompt.PromptRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.midorinext.android.ui.browser.mozaccompose.prompts.input.internalcopy.MimeType
import java.io.File

class FilePickerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @org.junit.Before fun configureAccessibility() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val deniedContext get() = object : ContextWrapper(context) {
        override fun checkPermission(permission: String, pid: Int, uid: Int) = PackageManager.PERMISSION_DENIED
    }

    @Test
    fun selectingAttachmentsNeedsNoRuntimePermissionAndCanBeRetriedAfterCancellation() {
        val registry = RecordingRegistry()
        var dismissed = 0
        var consumed = 0
        var selected: Array<Uri>? = null
        fun newRequest() = request(multiple = true, onMultiple = { selected = it }, onDismiss = { dismissed++ })
        var current by mutableStateOf<PromptRequest.File?>(newRequest())
        compose.setContent {
            CompositionLocalProvider(LocalContext provides deniedContext, LocalActivityResultRegistryOwner provides registry) {
                current?.let { FilePicker(it) { callback -> callback(); consumed++; current = null } }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(registry.permissions.isEmpty())
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, registry.intents.single().action)
            registry.dispatchResult(registry.code, Activity.RESULT_CANCELED, null)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, dismissed)
            assertEquals(1, consumed)
            current = newRequest()
        }
        compose.waitForIdle()
        val first = Uri.parse("content://fixture/documents/report.pdf")
        val second = Uri.parse("content://fixture/documents/photo.jpg")
        compose.runOnIdle {
            assertEquals(2, registry.intents.size)
            registry.dispatchResult(registry.code, Activity.RESULT_OK, Intent().apply {
                clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
            })
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertArrayEquals(arrayOf(first, second), selected)
            assertEquals(2, consumed)
            assertEquals(1, dismissed)
        }
    }

    @Test
    fun denyingExplicitCameraCaptureStillOpensDocumentsOnce() {
        val registry = RecordingRegistry()
        compose.setContent {
            CompositionLocalProvider(LocalContext provides deniedContext, LocalActivityResultRegistryOwner provides registry) {
                FilePicker(request(arrayOf("image/*"), capture = PromptRequest.File.FacingMode.ANY)) { it() }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(listOf(Manifest.permission.CAMERA), registry.permissions.single().toList())
            assertTrue(registry.intents.isEmpty())
            registry.dispatchResult(registry.code, mapOf(Manifest.permission.CAMERA to false))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, registry.intents.single().action)
            assertEquals(1, registry.permissions.size)
        }
    }

    @Test
    fun restoringWhilePickerIsOpenDoesNotLaunchASecondPicker() {
        val registry = RecordingRegistry()
        val restoration = StateRestorationTester(compose)
        var dismissed = 0
        val prompt = request(onDismiss = { dismissed++ })
        restoration.setContent {
            CompositionLocalProvider(LocalContext provides deniedContext, LocalActivityResultRegistryOwner provides registry) {
                FilePicker(prompt) { it() }
            }
        }
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, registry.intents.size)
            registry.dispatchResult(registry.code, Activity.RESULT_CANCELED, null)
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test
    fun fileFiltersAcceptExtensionsAndKeepCloudProvidersAvailable() {
        val intent = MimeType.Wildcard.buildIntent(context, request(arrayOf(".PDF", " image/jpeg ", "pdf"), multiple = true))
        assertTrue(MimeType.Wildcard.permission.isEmpty())
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertFalse(intent.hasExtra(Intent.EXTRA_LOCAL_ONLY))
        assertArrayEquals(arrayOf("application/pdf", "image/jpeg"), intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertEquals(listOf(Manifest.permission.CAMERA), MimeType.Image().permission)
        assertEquals(listOf(Manifest.permission.CAMERA), MimeType.Video.permission)
    }

    @Test
    fun cancellationNeverUploadsCaptureAndEmptySuccessfulCaptureIsRejected() {
        val file = File.createTempFile("file-picker-test", ".jpg", context.cacheDir)
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.feature.prompts.fileprovider", file)
            file.writeText("synthetic photo")
            assertTrue(filePickerResultUris(context, Activity.RESULT_CANCELED, Intent().setData(uri), uri, false).isEmpty())
            assertArrayEquals(arrayOf(uri), filePickerResultUris(context, Activity.RESULT_OK, null, uri, false))
            file.writeBytes(byteArrayOf())
            assertTrue(filePickerResultUris(context, Activity.RESULT_OK, null, uri, false).isEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun singleSelectionSupportsClipDataAndRejectsPrivatePaths() {
        val external = Uri.parse("content://fixture/document/file.pdf")
        val private = Uri.fromFile(File(context.filesDir, "credentials"))
        val data = Intent().apply {
            clipData = ClipData.newRawUri("", private).apply {
                addItem(ClipData.Item(external))
                addItem(ClipData.Item(Uri.parse("content://fixture/document/second.pdf")))
            }
        }
        assertArrayEquals(arrayOf(external), filePickerResultUris(context, Activity.RESULT_OK, data, null, false))
    }

    @Test
    fun galleryResultExtrasAreAcceptedOnlyAfterSuccessfulSelection() {
        val uri = Uri.parse("content://fixture/gallery/selected.jpg")
        for (extra in listOf(android.provider.MediaStore.EXTRA_OUTPUT, Intent.EXTRA_STREAM)) {
            val data = Intent().putExtra(extra, uri)
            assertArrayEquals(arrayOf(uri), filePickerResultUris(context, Activity.RESULT_OK, data, null, false))
            assertTrue(filePickerResultUris(context, Activity.RESULT_CANCELED, data, null, false).isEmpty())
        }
    }

    @Test
    fun unavailableOrRestrictedChooserFallsBackToDocumentsAndReportsTotalFailure() {
        for (failure in listOf(ActivityNotFoundException(), SecurityException())) {
            val actions = mutableListOf<String?>()
            var capture: Uri? = Uri.parse("content://fixture/stale")
            assertTrue(launchFilePicker(deniedContext, request(), { capture = it }) { intent ->
                actions += intent.action
                if (actions.size == 1) throw failure
            })
            assertEquals(listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT), actions)
            assertNull(capture)
        }
        assertFalse(launchFilePicker(deniedContext, request(), {}) { throw ActivityNotFoundException() })
    }

    @Test
    fun nativeSystemPickerReallyOpensAndCancellationReturnsToMidori() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var dismissed = false
        var consumed = false
        var visible by mutableStateOf(true)
        compose.setContent {
            if (visible) FilePicker(request(onDismiss = { dismissed = true })) { callback ->
                callback()
                consumed = true
                visible = false
            }
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
        var pickerPackage: String? = null
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            pickerPackage = root?.packageName?.toString() ?: instrumentation.uiAutomation.windows
                .firstOrNull { it.isActive || it.isFocused }?.root?.packageName?.toString()
            if (pickerPackage?.contains("documentsui") == true) break
            android.os.SystemClock.sleep(100)
        }
        try {
            assertTrue("Expected system file picker on API ${Build.VERSION.SDK_INT}, got $pickerPackage", pickerPackage?.contains("documentsui") == true)
            instrumentation.uiAutomation.waitForIdle(500, 5_000)
            File(context.cacheDir, "file-picker-api${Build.VERSION.SDK_INT}.png").outputStream().use { output ->
                instrumentation.uiAutomation.takeScreenshot().apply {
                    compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                    recycle()
                }
            }
        } finally {
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        }
        compose.waitUntil(10_000) { consumed }
        compose.runOnIdle { assertTrue(dismissed) }
    }

    private fun request(
        types: Array<String> = emptyArray(),
        multiple: Boolean = false,
        capture: PromptRequest.File.FacingMode = PromptRequest.File.FacingMode.NONE,
        onMultiple: (Array<Uri>) -> Unit = {},
        onDismiss: () -> Unit = {},
    ) = PromptRequest.File(types, multiple, capture, { _, _ -> }, { _, uris -> onMultiple(uris) }, onDismiss)

    private class RecordingRegistry : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        var code = 0
        val intents = mutableListOf<Intent>()
        val permissions = mutableListOf<Array<String>>()
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            code = requestCode
            when (input) {
                is Intent -> intents += input
                is Array<*> -> permissions += input.filterIsInstance<String>().toTypedArray()
            }
        }
    }
}
