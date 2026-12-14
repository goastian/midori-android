package org.midorinext.android.ui.browser

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mozilla.components.browser.icons.BrowserIcons
import mozilla.components.browser.icons.compose.Loader
import mozilla.components.browser.icons.compose.Placeholder
import mozilla.components.browser.icons.compose.WithIcon
import mozilla.components.browser.state.state.TabSessionState
import org.midorinext.android.R
import org.midorinext.android.newtab.isNativeHomeUrl

@Composable
fun BrowserTabStrip(
    tabs: List<TabSessionState>,
    selectedTabId: String?,
    browserIcons: BrowserIcons,
    onTabSelected: (String) -> Unit,
    onTabClosed: (String) -> Unit,
    onNewTab: () -> Unit,
    compact: Boolean = false,
) {
    val listState = rememberLazyListState()
    val tabIds = tabs.map { it.id }
    LaunchedEffect(selectedTabId, tabIds, compact) {
        val selectedIndex = tabs.indexOfFirst { it.id == selectedTabId }
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }
    val tabWidth = if (compact) 144.dp else 188.dp
    val tabHeight = if (compact) 48.dp else 42.dp
    val tabInset = if (compact) 6.dp else 0.dp
    val tabShape = RoundedCornerShape(18.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 48.dp else 54.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 8.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(tabs, key = { it.id }) { tab ->
                val isSelected = tab.id == selectedTabId
                Box(
                    modifier = Modifier
                        .width(tabWidth)
                        .height(tabHeight)
                        .clip(tabShape)
                        .clickable(role = Role.Tab) { onTabSelected(tab.id) }
                        .semantics { selected = isSelected },
                ) {
                    Box(
                        Modifier.matchParentSize().padding(vertical = tabInset).background(
                            color = if (isSelected) MaterialTheme.colorScheme.surface
                            else MaterialTheme.colorScheme.secondaryContainer,
                            shape = tabShape,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxSize().padding(start = if (compact) 8.dp else 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                            if (tab.content.private && tab.content.url.isBlank()) {
                                Image(
                                    painter = painterResource(R.drawable.icons_privacy_mask),
                                    contentDescription = null,
                                )
                            } else {
                                if (isNativeHomeUrl(tab.content.url)) {
                                    Image(painterResource(R.mipmap.ic_launcher_foreground), null)
                                } else tab.content.icon?.let { icon ->
                                    Image(bitmap = icon.asImageBitmap(), contentDescription = null)
                                } ?: browserIcons.Loader(url = tab.content.url, isPrivate = tab.content.private) {
                                    WithIcon { icon ->
                                        Image(painter = icon.painter, contentDescription = null)
                                    }
                                    Placeholder {
                                        Image(
                                            painter = painterResource(R.drawable.icons_internet),
                                            contentDescription = null,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = if (isNativeHomeUrl(tab.content.url)) stringResource(R.string.browser_new_tab)
                            else tab.content.title.ifBlank {
                                stringResource(
                                    if (tab.content.private) R.string.browser_new_tab_private
                                    else R.string.browser_new_tab
                                )
                            },
                            modifier = Modifier.weight(1f).padding(start = if (compact) 6.dp else 8.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Box(
                            modifier = Modifier
                                .size(if (compact) 48.dp else 36.dp)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.tab_tray_close_tab)) {
                                    onTabClosed(tab.id)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.icons_close),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.browser_new_tab), onClick = onNewTab),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.icons_add_tab),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
