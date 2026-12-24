package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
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

    static List<String> onlineOf(ServiceState state, List<String> rooms) {
        return rooms.stream().filter(room -> online(state, room)).toList();
    }

    /** The rooms of its group, itself among them. */
    static List<String> group(ServiceState state, String room) {
        return reported(state, room).map(Reported::members).orElse(List.of(room));
    }

    /**
     * Whose group it is: ours when no room in it that is online is one we did not choose. An offline member makes no
     * sound, and a chosen room that has dropped out does not count either.
     */
    static boolean ours(ServiceState state, String room, Collection<String> chosen) {
        return group(state, room).stream().allMatch(member -> chosen.contains(member) || !online(state, member));
    }

    static boolean sounding(ServiceState state, String room) {
        return reported(state, room).map(Reported::playback)
            .filter(playback -> "PLAYING".equals(playback) || "TRANSITIONING".equals(playback)).isPresent();
    }

    static boolean transitioning(ServiceState state, String room) {
        return reported(state, room).map(Reported::playback).filter("TRANSITIONING"::equals).isPresent();
    }

    /** Whether what the room has is this favourite; null stands for music that is no favourite. */
    static boolean favourite(ServiceState state, String room, String favourite) {
        return Objects.equals(favourite, reported(state, room).map(Reported::favourite).orElse(null));
    }

    /** The room a fade goes on: the one that has it already, or else the first that is online. */
    static String lead(Optional<ServiceState> state, List<String> rooms, String rampKey) {
        return state.flatMap(now -> rooms.stream().filter(room -> now.resource(path(room))
                .map(ResourceState::ramp).filter(ramp -> rampKey.equals(ramp.rampKey())).isPresent()).findFirst()
            .or(() -> rooms.stream().filter(room -> online(now, room)).findFirst())).orElse(rooms.get(0));
    }

    static boolean playing(ServiceState state, String room) {
        return reported(state, room).map(Reported::playback).filter("PLAYING"::equals).isPresent();
    }

    static boolean muted(ServiceState state, String room) {
        return reported(state, room).map(Reported::muted).orElse(false);
    }

    static Integer volume(ServiceState state, String room) {
        return reported(state, room).map(Reported::volume).orElse(null);
    }
}
