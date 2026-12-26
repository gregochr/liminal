package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandOutcome;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** One part of a session on its own, over a service that says exactly what a test puts there. */
abstract class Bench extends EngineFixture {

    /** A service's reads, as a test sets them. */
    static final class Reads implements ServiceReads {

        final Map<String, ResourceState> resources = new LinkedHashMap<>();
        boolean down;
        CommandLookup lookup = new CommandLookup.NotFound();
        int states;
        int lookups;
        /** The command last asked about. */
        String asked;

        @Override
        public Optional<ServiceState> state() {
            states++;
            return down ? Optional.empty() : Optional.of(new ServiceState(resources));
        }

        @Override
        public CommandLookup command(String commandId) {
            lookups++;
            asked = commandId;
            return lookup;
        }

        void put(String path, ResourceState resource) {
            resources.put(path, resource);
        }
    }

    Session sleeper() {
        return session(SessionId.sleep(USER, NOW), sleep());
    }

    Session waker(WakePlan plan) {
        return session(SessionId.wake(ALARM, NOW), plan);
    }

    Session session(SessionId id, SessionPlan plan) {
        return new Session(id, plan, Records.of(id, plan, NOW, NOW.plusSeconds(600)),
            new SessionContext(ports, (userId, title, body) -> alerts.add(title), null, store));
    }

    static Reported room(String playback, String favourite, int volume, List<String> group) {
        return new Reported(true, false, playback, group, group.get(0), favourite, volume, false, false, null, null,
            null);
    }

    static Reported lamp(boolean on, int brightness) {
        return new Reported(true, false, null, null, null, null, null, null, null, on,
            BigDecimal.valueOf(brightness), null);
    }

    static ResourceState at(Reported reported) {
        return new ResourceState(reported, null, null);
    }

    static RampMember member(String key, Instant startAt, long durationMs, int failures) {
        return new RampMember("command-1", key, "logarithmic", BigDecimal.valueOf(30), BigDecimal.ZERO, null, null,
            durationMs, startAt, startAt.plusMillis(durationMs), true, "running", failures, null, null);
    }

    static CommandLookup ended(String status, String reason, String by) {
        return new CommandLookup.Found(new CommandOutcome("command-1", "ramp", status, reason, by, "liminal", null,
            null, null, NOW));
    }
}
