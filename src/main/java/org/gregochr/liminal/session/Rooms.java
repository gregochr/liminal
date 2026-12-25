package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** What a state says of rooms. */
final class Rooms {

    /** What a room is doing: one answer, for the goal, the watch, a stop and the end actions alike. */
    enum Doing {
        /** It sounds the favourite. */
        OURS,
        /** It sounds something else, by name. */
        OTHER,
        /** It sounds something the service does not name, which it may not yet be able to. */
        UNNAMED,
        /** Nothing sounds in it. */
        SILENT,
        /** It, or the coordinator whose playback it reports, is not there to be heard from. */
        OFFLINE
    }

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

    /** The room that leads this one's group; itself where the state names none. */
    static String coordinator(ServiceState state, String room) {
        return reported(state, room).map(Reported::coordinator).orElse(room);
    }

    static List<String> group(ServiceState state, String room) {
        return reported(state, room).map(Reported::members).orElse(List.of());
    }

    /**
     * Whose group it is: ours when no room in it that is online is one we did not choose. An offline member makes no
     * sound, and a chosen room that has dropped out does not count either.
     */
    static boolean ours(ServiceState state, String room, Collection<String> chosen) {
        return group(state, room).stream().allMatch(member -> chosen.contains(member) || !online(state, member));
    }

    static Doing doing(ServiceState state, String room, String favourite) {
        if (!online(state, room) || !online(state, coordinator(state, room))) {
            return Doing.OFFLINE;
        }
        if (!playing(state, room) && !transitioning(state, room)) {
            return Doing.SILENT;
        }
        String named = reported(state, room).map(Reported::favourite).orElse(null);
        if (Objects.equals(favourite, named)) {
            return Doing.OURS;
        }
        return named == null ? Doing.UNNAMED : Doing.OTHER;
    }

    /** Whether a room sounds with no favourite named although the service knows its favourites. */
    static boolean tellsNames(HomeControlSonos sonos) {
        return sonos.catalogue().filter(catalogue -> !catalogue.favourites().isEmpty()).isPresent();
    }

    static boolean sounding(ServiceState state, String room) {
        Doing doing = doing(state, room, null);
        return doing != Doing.SILENT && doing != Doing.OFFLINE;
    }

    static boolean transitioning(ServiceState state, String room) {
        return reported(state, room).map(Reported::playback).filter("TRANSITIONING"::equals).isPresent();
    }

    /** The room a fade goes on: the one that has it already, or else the first that is online. */
    static String lead(Optional<ServiceState> state, List<String> rooms, String rampKey) {
        return state.flatMap(now -> rooms.stream().filter(room -> now.resource(path(room))
                .filter(resource -> resource.ramp() != null && rampKey.equals(resource.ramp().rampKey()))
                .isPresent()).findFirst()
            .or(() -> onlineOf(now, rooms).stream().findFirst())).orElse(rooms.get(0));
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
