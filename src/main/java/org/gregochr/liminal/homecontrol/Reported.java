package org.gregochr.liminal.homecontrol;

import java.math.BigDecimal;
import java.util.List;

/**
 * What a device last said, holding the members liminal reads from either service. A member the service left out or
 * sent as null is null here.
 *
 * @param online whether commands to it can work
 * @param gone true only when the device has left
 * @param playback the Sonos transport state, such as {@code PLAYING}
 * @param members the rooms of a Sonos room's group, empty for a sleeping portable
 * @param coordinator the key of the group's coordinator
 * @param favourite the key of the favourite a room is loaded with
 * @param volume a room's volume
 * @param muted whether a room's speaker is muted
 * @param fixedVolume whether a room's output is fixed
 * @param on whether any light of a Hue group is on
 * @param brightness a Hue group's brightness as a percentage
 * @param mirek a Hue group's colour temperature
 */
public record Reported(Boolean online, boolean gone, String playback, List<String> members, String coordinator,
    String favourite, Integer volume, Boolean muted, Boolean fixedVolume, Boolean on, BigDecimal brightness,
    Integer mirek) {

    /** Copies the members, so the state cannot change. */
    public Reported {
        members = members == null ? null : List.copyOf(members);
    }
}
