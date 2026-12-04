package org.midorinext.android.ui.browser.menu

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mozilla.components.concept.engine.HitResult
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import org.midorinext.android.R

@Composable
internal fun ContextMenuSheet(
    hit: HitResult,
    candidates: List<ContextMenuCandidate>,
    onDismissRequest: () -> Unit,
    onCandidateSelected: (ContextMenuCandidate) -> Unit,
) {
    var selected by remember { mutableStateOf<ContextMenuCandidate?>(null) }
    BrowserMenuSheet(
        onDismissRequest = {
            selected?.let(onCandidateSelected) ?: onDismissRequest()
        },
        navigation = { ContextMenuHeader(hit) },
    ) { dismiss ->
        BrowserMenuGroup {
            candidates.forEach { candidate ->
                BrowserMenuRow(
                    text = candidate.label,
                    icon = contextMenuIcon(candidate.id),
                    enabled = selected == null,
                    modifier = Modifier.testTag("context_menu_${candidate.id.substringAfterLast('.')}"),
                    onClick = {
                        selected = candidate
                        dismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun ContextMenuHeader(hit: HitResult) {
    val title = when (hit) {
        is HitResult.UNKNOWN -> hit.linkText
        is HitResult.IMAGE -> hit.title
        is HitResult.VIDEO -> hit.title
        is HitResult.AUDIO -> hit.title
        else -> null
    }?.takeIf { it.isNotBlank() }?.take(ContextMenuCandidate.MAX_TITLE_LENGTH)
    val url = when (hit) {
        is HitResult.IMAGE_SRC -> hit.uri
        else -> hit.src
    }.take(ContextMenuCandidate.MAX_TITLE_LENGTH)
    Row(
        modifier = Modifier.fillMaxWidth().testTag("context_menu_sheet")
            .padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(R.drawable.icons_internet), contentDescription = null,
            modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(url, style = if (title == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun contextMenuIcon(id: String): Int = when (id.substringAfterLast('.')) {
    "open_in_new_tab", "open_image_in_new_tab" -> R.drawable.icons_add_tab
    "open_in_private_tab" -> R.drawable.icons_privacy_mask
    "copy_link", "copy_link_text", "copy_image", "copy_image_location", "copy_email_address" -> R.drawable.icons_paste
    "download_link", "save_image", "save_video" -> R.drawable.icons_download
    "share_link", "share_image", "share_email" -> R.drawable.icons_share
    "add_to_contact" -> R.drawable.icons_account
    else -> R.drawable.icons_open
}
