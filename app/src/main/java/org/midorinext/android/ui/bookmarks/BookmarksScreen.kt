package org.midorinext.android.ui.bookmarks

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import org.midorinext.android.preferences.app.BookmarkSortOrder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import org.midorinext.android.R
import org.midorinext.android.ui.widgets.ScreenHeader

@Composable
fun BookmarksScreen(
    onBrowse: () -> Unit,
    viewModel: BookmarksScreenViewModel = hiltViewModel()
) {
    val lazyListState = rememberLazyListState()
    val isRootFolder by viewModel.isRootFolder.collectAsStateWithLifecycle()
    val folder by viewModel.folder.collectAsStateWithLifecycle()

    BackHandler(!isRootFolder) {
        folder.parentGuid?.let { viewModel.visitFolder(it) }
    }

    Column(modifier = Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = folder.title ?: stringResource(id = R.string.bookmarks),
            scrollableState = lazyListState,
            actions = {
                BookmarkSortAction(viewModel)
                NewFolderAction(viewModel)
            }
        )
        BookmarksList(viewModel = viewModel, lazyListState = lazyListState, onBrowse = onBrowse)
    }
}

@Composable
fun NewFolderAction(viewModel: BookmarksScreenViewModel) {
    var showCreateFolderDialog by remember { mutableStateOf(false) }

    IconButton(onClick = { showCreateFolderDialog = true }) {
        Icon(painter = painterResource(id = R.drawable.icons_folder_add), contentDescription = "Add folder") // TODO change icon
    }
    if (showCreateFolderDialog) {
        BookmarkEditDialog(
            onSubmit = { title, _ ->
                viewModel.addFolder(title, viewModel.folderGuid)
            },
            onDismiss = { showCreateFolderDialog = false }
        )
    }
}


@Composable
private fun BookmarkSortAction(viewModel: BookmarksScreenViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val selected by viewModel.sortOrder.collectAsStateWithLifecycle()
    val choices = listOf(
        BookmarkSortOrder.BOOKMARK_SORT_ALPHABETICAL to R.string.bookmarks_sort_alphabetical,
        BookmarkSortOrder.BOOKMARK_SORT_NEWEST to R.string.bookmarks_sort_newest,
        BookmarkSortOrder.BOOKMARK_SORT_OLDEST to R.string.bookmarks_sort_oldest,
        BookmarkSortOrder.BOOKMARK_SORT_MODIFIED to R.string.bookmarks_sort_modified,
        BookmarkSortOrder.BOOKMARK_SORT_ACCESSED to R.string.bookmarks_sort_accessed,
        BookmarkSortOrder.BOOKMARK_SORT_CUSTOM to R.string.bookmarks_sort_custom,
    )
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.bookmarks_sort)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (order, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    leadingIcon = { RadioButton(selected = selected == order, onClick = null) },
                    onClick = {
                        viewModel.sortBookmarks(order)
                        expanded = false
                    }
                )
            }
        }
    }
}
