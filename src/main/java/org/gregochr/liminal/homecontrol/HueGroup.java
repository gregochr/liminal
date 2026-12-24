package org.gregochr.liminal.homecontrol;

import java.util.regex.Pattern;

/**
 * A Hue room or zone, as {@code rooms/<key>} or {@code zones/<key>}.
 *
 * @param kind {@code rooms} or {@code zones}
 * @param key the group's key
 */
public record HueGroup(String kind, String key) {

    private static final Pattern PATH = Pattern.compile("(rooms|zones)/([a-z][a-z0-9_]{0,31})");

    /** Refuses a group that is neither a room nor a zone with a well-formed key. */
    public HueGroup {
        if (!PATH.matcher(kind + "/" + key).matches()) {
            throw new IllegalArgumentException("Not a Hue room or zone: " + kind + "/" + key);
        }
    }

    /**
     * Reads a resource path.
     *
     * @param path such as {@code zones/guest_room}
     * @return the group
     */
    public static HueGroup parse(String path) {
        int slash = path.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("Not a Hue room or zone: " + path);
        }
        return new HueGroup(path.substring(0, slash), path.substring(slash + 1));
    }

    /**
     * The resource path.
     *
     * @return {@code <kind>/<key>}
     */
    public String path() {
        return kind + "/" + key;
    }
}
