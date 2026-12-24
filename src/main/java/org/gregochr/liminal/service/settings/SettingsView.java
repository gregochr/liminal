package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.model.Choice;
import org.gregochr.liminal.model.PlaybackConfig;

import java.util.List;

/**
 * A user's settings as {@code GET /api/config} shows them.
 *
 * @param sonosEnabled whether music is used
 * @param sonosRooms the rooms, the coordinator first
 * @param wakeFavourite what wakes, or null
 * @param sleepFavourite what plays at sleep, or null
 * @param sleepMinutes how long the sleep fade lasts
 * @param sleepCurve {@code linear} or {@code logarithmic}
 * @param hueEnabled whether lights are used
 * @param hueGroups the Hue rooms and zones
 */
public record SettingsView(boolean sonosEnabled, List<Room> sonosRooms, Favourite wakeFavourite,
        Favourite sleepFavourite, int sleepMinutes, String sleepCurve, boolean hueEnabled, List<Group> hueGroups) {

    /** A Sonos room. */
    public record Room(String key, String name) {
    }

    /** A Sonos favourite. */
    public record Favourite(String key, String name) {
    }

    /** A Hue room or zone, as {@code rooms/<key>} or {@code zones/<key>}. */
    public record Group(String resource, String name) {
    }

    /** Copies the lists. */
    public SettingsView {
        sonosRooms = List.copyOf(sonosRooms);
        hueGroups = List.copyOf(hueGroups);
    }

    static SettingsView of(PlaybackConfig config) {
        return new SettingsView(config.isSonosEnabled(),
            config.getSonosRooms().stream().map(room -> new Room(room.key(), room.name())).toList(),
            favourite(config.getWakeFavourite()), favourite(config.getSleepFavourite()), config.getSleepMinutes(),
            config.getSleepCurve(), config.isHueEnabled(),
            config.getHueGroups().stream().map(group -> new Group(group.key(), group.name())).toList());
    }

    private static Favourite favourite(Choice choice) {
        return choice == null ? null : new Favourite(choice.key(), choice.name());
    }
}
