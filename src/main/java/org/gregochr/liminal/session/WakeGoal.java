package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.SonosCatalogue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Whether the wake's music is as it should be. */
final class WakeGoal {

    private final HomeControlSonos sonos;
    private final WakePlan plan;
    private Map<String, Integer> caps = Map.of();

    WakeGoal(HomeControlSonos sonos, WakePlan plan) {
        this.sonos = sonos;
        this.plan = plan;
    }

    /**
     * The coordinator plays the favourite to exactly these rooms, none is muted, and either this run's own play
     * succeeded or every room is loud enough. Music that was already playing quietly is not a wake.
     */
    boolean met(ServiceState state, List<String> use, boolean ownPlay) {
        String coordinator = use.get(0);
        boolean playing = Rooms.playing(state, coordinator) && Rooms.grouped(state, coordinator, use)
            && plan.favourite().equals(Rooms.reported(state, coordinator).map(Reported::favourite).orElse(null));
        return playing && use.stream().noneMatch(room -> muted(state, room))
            && (ownPlay || use.stream().allMatch(room -> loudEnough(state, room)));
    }

    boolean muted(ServiceState state, String room) {
        return Rooms.reported(state, room).map(Reported::muted).orElse(false);
    }

    private boolean loudEnough(ServiceState state, String room) {
        int needed = Math.min(plan.levels().start(), cap(room));
        return Rooms.reported(state, room).map(Reported::volume).filter(volume -> volume >= needed).isPresent();
    }

    /** The room's volume cap, from the catalogue once it can be read. */
    private int cap(String room) {
        if (caps.isEmpty()) {
            sonos.catalogue().ifPresent(catalogue -> caps = catalogue.rooms().stream()
                .filter(entry -> entry.volumeCap() != null)
                .collect(Collectors.toMap(SonosCatalogue.Room::key, SonosCatalogue.Room::volumeCap)));
        }
        return caps.getOrDefault(room, Integer.MAX_VALUE);
    }
}
