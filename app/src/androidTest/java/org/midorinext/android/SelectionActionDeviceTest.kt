package org.midorinext.android

import android.app.Activity
import android.view.MenuItem
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection

class SelectionActionDeviceTest {
    @Test fun staleMenuActionsAreIgnoredWithoutClearingTheNewSelection() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val delegate = Delegate()
            val previous = TestSelection()
            previous.availableActions.add(SelectionActionDelegate.ACTION_COPY)
            delegate.select(previous)
            val replacement = TestSelection()
            replacement.availableActions.add(SelectionActionDelegate.ACTION_SELECT_ALL)
            delegate.select(replacement)

            assertFalse(delegate.perform(SelectionActionDelegate.ACTION_COPY))
            assertEquals(0, previous.executed)
            assertEquals(0, replacement.executed)
            assertEquals(0, delegate.cleared)
        }
    }

    @Test fun availableActionsStillExecuteAndCopyClearsTheSelection() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (action in listOf(SelectionActionDelegate.ACTION_COPY, SelectionActionDelegate.ACTION_CUT,
                SelectionActionDelegate.ACTION_PASTE, SelectionActionDelegate.ACTION_SELECT_ALL)) {
                val delegate = Delegate()
                val selection = TestSelection()
                selection.availableActions.add(action)
                delegate.select(selection)

                assertTrue(delegate.perform(action))
                assertEquals(1, selection.executed)
                assertEquals(if (action == SelectionActionDelegate.ACTION_COPY) 1 else 0, delegate.cleared)
            }
        }
    }

    @Test fun aDismissedSelectionCannotExecuteALateClick() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            assertFalse(Delegate().perform(SelectionActionDelegate.ACTION_PASTE))
        }
    }

    private class TestSelection : Selection() {
        var executed = 0
        override fun execute(action: String) {
            if (!isActionAvailable(action)) super.execute(action)
            executed++
        }
    }

    private class Delegate : BasicSelectionActionDelegate(Activity()) {
        var cleared = 0
        fun select(selection: Selection) { mSelection = selection }
        fun perform(action: String): Boolean = performAction(action, Proxy.newProxyInstance(
            MenuItem::class.java.classLoader, arrayOf(MenuItem::class.java),
        ) { _, _, _ -> null } as MenuItem)
        override fun clearSelection() { cleared++ }
    }
}
