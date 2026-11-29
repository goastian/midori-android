package org.mozilla.geckoview;

import android.view.MenuItem;
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection;

public class BasicSelectionActionDelegate {
    public Selection selection;
    public int externalActions;
    public int clears;

    public boolean performAction(String id, MenuItem item) {
        if (id.equals("android.intent.action.PROCESS_TEXT")) {
            externalActions++;
            return true;
        }
        if (selection == null) return false;
        selection.execute(id);
        if (id.equals("copy")) clears++;
        return true;
    }
}
