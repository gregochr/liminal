package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** What a fresh state says about rooms. */
final class Rooms {

    private Rooms() {
    }

    static String path(String room) {
        return "rooms/" + room;
    }

    static Optional<Reported> reported(ServiceState state, String room) {
        return state.resource(path(room)).map(ResourceState::reported);
    }

    static boolean online(ServiceState state, String room) {
        return reported(state, room).map(Reported::online).orElse(false);
    }

    static boolean playing(ServiceState state, String room) {
        return reported(state, room).map(Reported::playback).filter("PLAYING"::equals).isPresent();
    }

    /** Whether the room's group is exactly these rooms. */
    static boolean grouped(ServiceState state, String room, List<String> rooms) {
        return reported(state, room).map(Reported::members)
            .filter(members -> new HashSet<>(members).equals(new HashSet<>(rooms))).isPresent();
    }

    static List<String> onlineOf(ServiceState state, List<String> rooms) {
        return rooms.stream().filter(room -> online(state, room)).toList();
    }
}
