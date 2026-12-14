package org.midorinext.android.ui.browser.mozaccompose

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import org.midorinext.android.R
import org.midorinext.android.legacy.ClFeature
import org.midorinext.android.mozac.downloads.openDownloadedFile
import org.midorinext.android.mozac.pdf.PagePrintFailure
import org.midorinext.android.ui.MidoriApplicationViewModel
import org.midorinext.android.ui.browser.BrowserScreenViewModel
import org.midorinext.android.ui.browser.toolbar.displayToolbarHeight
import org.midorinext.android.ui.browser.toolbar.useCompactTabStrip
import org.midorinext.android.preferences.app.ToolbarPosition
import org.midorinext.android.ui.browser.mozaccompose.downloads.DownloadFeature
import org.midorinext.android.ui.browser.mozaccompose.permissions.PermissionsFeature
import org.midorinext.android.ui.browser.mozaccompose.prompts.PromptFeature
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.R as mozacR


@Composable
fun GlobalFeatures(
    appViewModel: MidoriApplicationViewModel = hiltViewModel(),
    viewModel: BrowserScreenViewModel = hiltViewModel(),
    contextMenuGestureState: ContextMenuGestureState,
    onManageLogins: (() -> Unit)? = null,
) {
    MediaFullscreenFeature(engine = viewModel.engine, store = viewModel.store)

    FullScreenFeature(
        store = viewModel.store,
        toolbarState = viewModel.toolbarState,
        sessionUseCases = viewModel.sessionUseCases,
        onEnterFullscreen = { viewModel.updateShowFindInPage(false) },
    )

    WindowFeature(
        store = viewModel.store,
        tabsUseCases = viewModel.tabsUseCases
    )

    ContextMenuFeature(
        store = viewModel.store,
        client = viewModel.client,
        tabsUseCases = viewModel.tabsUseCases,
        contextMenuUseCases = viewModel.contextMenuUseCases,
        gestureState = contextMenuGestureState,
        showSnackbar = { message, action, dismiss, duration ->
            appViewModel.showSnackbar(message, action, dismiss, duration)
        }
    )

    PermissionsFeature(
        store = viewModel.store,
        storage = viewModel.permissionStorage
    )

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfSaveFailedText = stringResource(id = R.string.menu_save_as_pdf_failed)
    val printFailedText = stringResource(id = R.string.menu_print_failed)
    val completedDownloadText = stringResource(id = mozacR.string.mozac_feature_downloads_completed_notification_text2)
    val failedDownloadText = stringResource(id = mozacR.string.mozac_feature_downloads_failed_notification_text2)
    DownloadFeature(
        store = viewModel.store,
        useCases = viewModel.downloadUseCases,
        downloadManager = viewModel.downloadManager,
        fileSizeFormatter = viewModel.fileSizeFormatter,
        onDownloadStopped = { state, _, status ->
            if (status == DownloadState.Status.COMPLETED) {
                appViewModel.showSnackbar(
                    completedDownloadText,
                    MidoriApplicationViewModel.SnackbarAction("Open") {
                        scope.launch { context.openDownloadedFile(state) }
                    }
                )
            } else if (status == DownloadState.Status.FAILED) {
                appViewModel.showSnackbar(failedDownloadText)
            }
        },
        showSnackbar = { message, action -> appViewModel.showSnackbar(message, action) }
    )

    LaunchedEffect(viewModel.pagePrintEvents, pdfSaveFailedText, printFailedText) {
        viewModel.pagePrintEvents.failures.collect { failure ->
            val message = when (failure) {
                PagePrintFailure.SAVE_TO_PDF -> pdfSaveFailedText
                PagePrintFailure.PRINT -> printFailedText
            }
            appViewModel.showSnackbar(message)
        }
    }

    val appPreferences by viewModel.appPreferences.collectAsStateWithLifecycle()
    val toolbarPosition by viewModel.toolbarState.toolbarPosition.collectAsStateWithLifecycle()
    val hideToolbarOnScroll by viewModel.toolbarState.shouldHideOnScroll.collectAsStateWithLifecycle()
    PromptFeature(
        store = viewModel.store,
        exitFullscreenUseCase = viewModel.sessionUseCases.exitFullscreen,
        appPreferences = appPreferences,
        loginRepository = viewModel.loginRepository,
        onManageLogins = onManageLogins,
        hideAutofillSuggestions = viewModel.toolbarState.hasFocus,
        autofillBottomPadding = if (toolbarPosition == ToolbarPosition.BOTTOM &&
            (!hideToolbarOnScroll || viewModel.toolbarState.visible)
        ) displayToolbarHeight(appPreferences.useCompactTabStrip) else 0.dp,
    )

    ClFeature()

    EngineSettingsFeature(
        engine = viewModel.engine,
        appPreferences = appPreferences,
    )

    val session by viewModel.currentEngineSession.collectAsStateWithLifecycle()
    ToolbarAlwaysVisibleWhenScrolledToTopFeature(
        toolbarState = viewModel.toolbarState,
        session = session
    )
}
