package org.gregochr.liminal.support;

import org.gregochr.liminal.homecontrol.HueCatalogue;
import org.gregochr.liminal.homecontrol.SonosCatalogue;

import java.util.List;

/** Invented catalogues. */
public final class Catalogues {

    private Catalogues() {
    }

    public static SonosCatalogue.Room room(String key, String name) {
        return new SonosCatalogue.Room(key, "id-" + key, name, 60, true);
    }

    public static SonosCatalogue.Favourite favourite(String key, String name, String type, boolean playable) {
        return new SonosCatalogue.Favourite(key, "id-" + key, name, type, playable, false);
    }

    /** Two rooms; two radio stations, a playlist and a station that cannot be played. */
    public static SonosCatalogue sonos() {
        return new SonosCatalogue(
            List.of(room("atrium", "Atrium"), new SonosCatalogue.Room("gallery", "id-g", "Gallery", null, false)),
            List.of(favourite("birdsong", "Birdsong FM", "radio", true),
                favourite("rainfall", "Rainfall FM", "radio", true),
                favourite("mixtape", "Mixtape", "playlist", true),
                favourite("silent", "Silent FM", "radio", false)));
    }

    public static HueCatalogue.Group group(String key, String name, String... lights) {
        return new HueCatalogue.Group(key, "id-" + key, name, List.of(lights), true);
    }

    /** Two rooms and a zone holding the first room's light. */
    public static HueCatalogue hue() {
        return new HueCatalogue(
            List.of(group("atrium", "Atrium", "l1", "l2"), group("gallery", "Gallery", "l3")),
            List.of(group("downstairs", "Downstairs", "l2", "l9")));
    }
}
