package org.gregochr.liminal.session;

/** Tells the user something they must not miss, by push. */
@FunctionalInterface
public interface Alerts {

    /**
     * Sends an alert. It may fail; the engine carries on.
     *
     * @param userId whom to tell
     * @param title the alert's title
     * @param body what it says
     */
    void alert(long userId, String title, String body);
}
