package org.mozilla.geckoview;

public class GeckoSession {
    public interface SelectionActionDelegate {
        class Selection {
            public boolean available;
            public int executions;

            public boolean isActionAvailable(String action) { return available; }

            public void execute(String action) {
                if (!isActionAvailable(action)) throw new IllegalStateException("Action not available");
                executions++;
            }
        }
    }
}
