package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.ListedCommand;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Who did it: whether a command of another client's, the deck's say, has stopped or moved the music. */
final class Persons {

    private static final Set<String> STOPS = Set.of("pause", "playpause", "stop", "play", "favourite", "stream",
        "group", "ungroup", "group-toggle");

    /** A state is read every few seconds, so what was last heard may be this much after what stopped it. */
    private static final Duration SLACK = Duration.ofSeconds(10);

    private Persons() {
    }

    /**
     * Whether another client has sent one since then to any of these rooms or their coordinators. A listing that cannot
     * be read says nothing, so that a silence then counts as a loss.
     */
    static boolean since(HomeControlSonos sonos, ServiceState state, List<String> rooms, Instant since) {
        Set<String> asked = new LinkedHashSet<>(rooms);
        rooms.forEach(room -> asked.add(Rooms.coordinator(state, room)));
        Instant from = since.minus(SLACK);
        return asked.stream().anyMatch(room -> sonos.commands(room).orElse(List.of()).stream()
            .anyMatch(command -> person(command, from)));
    }

    private static boolean person(ListedCommand command, Instant from) {
        return !HomeControlSonos.CLIENT.equals(command.clientId()) && STOPS.contains(command.command())
            && command.at().isAfter(from);
    }
}
