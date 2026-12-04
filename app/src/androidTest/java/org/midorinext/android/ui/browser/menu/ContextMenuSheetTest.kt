package org.midorinext.android.ui.browser.menu

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import mozilla.components.concept.engine.HitResult
import mozilla.components.feature.contextmenu.ContextMenuCandidate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.midorinext.android.BuildConfig
import org.midorinext.android.ui.theme.MidoriBrowserTheme

class ContextMenuSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun largeTextKeepsLastActionReachableAndSelectionRunsOnce() {
        check(BuildConfig.DEBUG)
        var open by mutableStateOf(true)
        val selected = mutableListOf<String>()
        val candidates = (0..14).map { index ->
            ContextMenuCandidate("fixture.$index", "Context action $index", { _, _ -> true }, { _, _ -> })
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                MidoriBrowserTheme(darkTheme = false) {
                    if (open) ContextMenuSheet(
                        hit = HitResult.UNKNOWN("https://example.com/link", "A linked page"),
                        candidates = candidates,
                        onDismissRequest = { open = false },
                        onCandidateSelected = { selected += it.id; open = false },
                    )
                }
            }
        }
        compose.onNodeWithText("A linked page").assertIsDisplayed()
        compose.onNodeWithText("https://example.com/link").assertIsDisplayed()
        compose.onNodeWithTag("context_menu_14").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("fixture.14"), selected)
        compose.onNodeWithTag("context_menu_sheet").assertDoesNotExist()
    }

    @Test fun darkLinkedImageMenuClosesWithBackOutsideTapAndSwipe() {
        check(BuildConfig.DEBUG)
        var open by mutableStateOf(true)
        var actions = 0
        compose.setContent {
            MidoriBrowserTheme(darkTheme = true) {
                if (open) ContextMenuSheet(
                    hit = HitResult.IMAGE_SRC("https://example.com/image.png", "https://example.com/link"),
                    candidates = listOf(ContextMenuCandidate("fixture.copy_link", "Copy link", { _, _ -> true }, { _, _ -> })),
                    onDismissRequest = { open = false },
                    onCandidateSelected = { actions++ },
                )
            }
        }
        compose.onNodeWithText("https://example.com/link").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(5_000) { !open }
        compose.runOnIdle { open = true }
        compose.onNodeWithTag("context_menu_sheet").assertIsDisplayed()
        compose.onNode(isRoot() and hasAnyDescendant(hasTestTag("context_menu_sheet")))
            .performTouchInput { click(androidx.compose.ui.geometry.Offset(center.x, 20f)) }
        compose.waitUntil(5_000) { !open }
        compose.runOnIdle { open = true }
        compose.onNodeWithTag("context_menu_sheet").performTouchInput { swipeDown(durationMillis = 300) }
        compose.waitUntil(5_000) { !open }
        assertEquals(0, actions)
    }
}
