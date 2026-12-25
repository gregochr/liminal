package org.gregochr.liminal.service.live;

/** The kinds of banner. */
public enum BannerKind {
    SONOS_UNREACHABLE,
    HUE_UNREACHABLE,
    ROOM_OFFLINE,
    ROOM_MISSING,
    FAVOURITE_MISSING,
    LIGHT_MISSING,
    NOT_SET_UP,
    NO_ALERTS,
    /** A stop gave up: the named room or light may still be on. */
    STOP_FAILED
}
