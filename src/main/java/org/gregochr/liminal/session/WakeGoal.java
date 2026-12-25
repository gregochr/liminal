package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.SonosCatalogue;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Whether a wake's music is as it should be, read from the state and, for the caps, the catalogue. */
final class WakeGoal {

    private final HomeControlSonos sonos;
    private final WakePlan plan;
    private final String key;
    private Map<String, Integer> caps = Map.of();

    WakeGoal(HomeControlSonos sonos, WakePlan plan, String key) {
        this.sonos = sonos;
        this.plan = plan;
        this.key = key;
    }

    /**
     * The first room sounds the favourite to all of these and to nobody we did not choose, none is muted, no other
     * fade is at work on it, and either this run's own play succeeded or every room is loud enough. Music that was
     * already playing quietly is not a wake.
     */
    boolean met(ServiceState state, List<String> use, List<String> chosen, boolean ownPlay, int level) {
        String lead = use.get(0);
        boolean playing = Rooms.playing(state, lead)
            && Rooms.doing(state, lead, plan.favourite()) == Rooms.Doing.OURS
            && Rooms.ours(state, lead, chosen)
            && Rooms.group(state, lead).containsAll(use);
        // An older sleep's fade would take this music down to nothing; a play with a volume cancels it.
        boolean faded = state.resource(Rooms.path(lead)).map(ResourceState::ramp)
            .filter(ramp -> !key.equals(ramp.rampKey())).isPresent();
        return playing && !faded && use.stream().noneMatch(room -> Rooms.muted(state, room))
            && (ownPlay || use.stream().allMatch(room -> loudEnough(state, room, level)));
    }

    private boolean loudEnough(ServiceState state, String room, int level) {
        int needed = Math.min(level, cap(room));
        Integer volume = Rooms.volume(state, room);
        return volume != null && volume >= needed;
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
