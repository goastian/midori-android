package org.midorinext.android.ui.browser.mozaccompose.prompts.input

import android.app.Activity.RESULT_OK
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.midorinext.android.R
import org.midorinext.android.ui.browser.mozaccompose.prompts.input.internalcopy.MimeType
import mozilla.components.concept.engine.prompt.PromptRequest
import mozilla.components.support.ktx.android.content.isPermissionGranted
import mozilla.components.support.ktx.android.net.isUnderPrivateAppDirectory
import mozilla.components.support.utils.ext.getParcelableExtraCompat

@Composable
fun FilePicker(
    request: PromptRequest.File,
    consume: (() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var stage by rememberSaveable(request.uid) { mutableStateOf(FilePickerStage.INITIAL) }
    var captureUri by rememberSaveable(request.uid) { mutableStateOf<Uri?>(null) }

    val chooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        consume {
            val uris = filePickerResultUris(context, result.resultCode, result.data, captureUri, request.isMultipleFilesSelection)
            when {
                uris.isEmpty() -> request.onDismiss()
                request.isMultipleFilesSelection -> request.onMultipleFilesSelected(context, uris)
                else -> request.onSingleFileSelected(context, uris.first())
            }
        }
        captureUri = null
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { stage = FilePickerStage.PERMISSION_RESOLVED }

    LaunchedEffect(request.uid, stage) {
        if (stage != FilePickerStage.INITIAL && stage != FilePickerStage.PERMISSION_RESOLVED) return@LaunchedEffect
        val captureType = MimeType.values().firstOrNull { it.shouldCapture(request.mimeTypes, request.captureMode) }
        if (stage == FilePickerStage.INITIAL && captureType != null && !context.isPermissionGranted(captureType.permission)) {
            stage = FilePickerStage.WAITING_FOR_PERMISSION
            permissionLauncher.launch(captureType.permission.toTypedArray())
        } else {
            stage = FilePickerStage.LAUNCHED
            val launched = launchFilePicker(context, request, { captureUri = it }, chooserLauncher::launch)
            if (!launched) {
                Toast.makeText(context, R.string.file_picker_unavailable, Toast.LENGTH_LONG).show()
                consume { request.onDismiss() }
            }
        }
    }
}

private enum class FilePickerStage { INITIAL, WAITING_FOR_PERMISSION, PERMISSION_RESOLVED, LAUNCHED }

internal data class FilePickerLaunch(val intent: Intent, val captureUri: Uri?)

internal fun buildFilePickerLaunch(context: Context, request: PromptRequest.File): FilePickerLaunch {
    val captures = MimeType.values().filter { it !is MimeType.Wildcard }
        .filter { it.matches(request.mimeTypes) && context.isPermissionGranted(it.permission) }
        .mapNotNull { type -> type.buildIntent(context, request)?.let { type to it } }
    val capture = captures.firstOrNull { (type, _) -> type.shouldCapture(request.mimeTypes, request.captureMode) }?.second
    val captureUri = (capture ?: captures.firstOrNull()?.second)
        ?.getParcelableExtraCompat(MediaStore.EXTRA_OUTPUT, Uri::class.java)
    if (capture != null) return FilePickerLaunch(capture, captureUri)

    val documents = MimeType.Wildcard.buildIntent(context, request)
    val intent = if (captures.isEmpty()) documents else Intent.createChooser(documents, null).apply {
        putExtra(Intent.EXTRA_INITIAL_INTENTS, captures.map { it.second }.toTypedArray())
    }
    return FilePickerLaunch(intent, captureUri)
}

internal fun launchFilePicker(
    context: Context,
    request: PromptRequest.File,
    onCaptureUri: (Uri?) -> Unit,
    launch: (Intent) -> Unit,
): Boolean {
    try {
        val picker = buildFilePickerLaunch(context, request)
        onCaptureUri(picker.captureUri)
        launch(picker.intent)
        return true
    } catch (e: ActivityNotFoundException) {
        Log.w("FilePicker", "File selection activity unavailable", e)
    } catch (e: SecurityException) {
        Log.w("FilePicker", "File selection activity denied access", e)
    }

    onCaptureUri(null)
    return try {
        launch(MimeType.Wildcard.buildIntent(context, request).setAction(Intent.ACTION_GET_CONTENT))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w("FilePicker", "Document selection activity unavailable", e)
        false
    } catch (e: SecurityException) {
        Log.w("FilePicker", "Document selection activity denied access", e)
        false
    }
}

internal fun filePickerResultUris(
    context: Context,
    resultCode: Int,
    data: Intent?,
    captureUri: Uri?,
    multiple: Boolean,
): Array<Uri> {
    if (resultCode != RESULT_OK) return emptyArray()
    val uris = data?.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
        ?.filterNotNull()?.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(data?.data
            ?: data?.getParcelableExtraCompat(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            ?: data?.getParcelableExtraCompat(Intent.EXTRA_STREAM, Uri::class.java)
            ?: captureUri)
    return uris.filterNotNull().distinct().filter { uri ->
        !uri.isUnderPrivateAppDirectory(context) && (uri != captureUri || hasCapturedData(context, uri))
    }.let { if (multiple) it else it.take(1) }.toTypedArray()
}

private fun hasCapturedData(context: Context, uri: Uri): Boolean = try {
    context.contentResolver.openInputStream(uri)?.use { it.read() != -1 } == true
} catch (_: java.io.IOException) {
    false
} catch (_: SecurityException) {
    false
}
