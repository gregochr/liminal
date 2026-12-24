package org.gregochr.liminal.homecontrol;

import java.util.Map;

/**
 * Hears what a follower learns. Calls come on the follower's own thread, after its state is updated, so they should
 * be quick. A call that throws is logged and does not stop the follower.
 */
public interface HomeControlListener {

    /**
     * A snapshot replaced everything.
     *
     * @param resources every resource by path
     */
    default void onSnapshot(Map<String, ResourceState> resources) {
    }

    /**
     * One resource changed.
     *
     * @param resource the path
     * @param state its state
     */
    default void onState(String resource, ResourceState state) {
    }

    /**
     * A command ended.
     *
     * @param resource the path it ran on
     * @param outcome how
     */
    default void onCommand(String resource, CommandOutcome outcome) {
    }

    /** The catalogue changed and should be read again. */
    default void onCatalogueChanged() {
    }

    /**
     * The service restarted. It is told before the snapshot that brought the news.
     *
     * @param previous the old epoch
     * @param current the new one
     */
    default void onEpochChange(String previous, String current) {
    }
}
