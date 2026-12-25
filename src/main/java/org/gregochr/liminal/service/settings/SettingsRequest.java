package org.gregochr.liminal.service.settings;

import java.util.List;

/**
 * The body of {@code PUT /api/config}: the whole of the settings. Names are not read; the catalogue's are used.
 *
 * @param sonosEnabled whether music is used
 * @param sonosRooms the rooms, the coordinator first
 * @param wakeFavourite what wakes, or null for none
 * @param sleepFavourite what plays at sleep, or null for none
 * @param sleepMinutes how long the sleep fade lasts
 * @param sleepCurve {@code linear} or {@code logarithmic}
 * @param hueEnabled whether lights are used
 * @param hueGroups the Hue rooms and zones
 */
public record SettingsRequest(Boolean sonosEnabled, List<Ref> sonosRooms, Ref wakeFavourite, Ref sleepFavourite,
        Integer sleepMinutes, String sleepCurve, Boolean hueEnabled, List<GroupRef> hueGroups) {

    /** A room or a favourite, by key. */
    public record Ref(String key) {
    }

    /** A Hue room or zone, by resource. */
    public record GroupRef(String resource) {
    }
}
