package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A settler over a scripted service, on a clock only the waiting moves. */
abstract class SettlerFixture {

    static final String ID = "00000000-0000-4000-8000-000000000042";

    static final String OTHER = "00000000-0000-4000-8000-000000000043";

    static final String ROOM = "rooms/lounge";

    static final Instant STARTS = MutableClock.START.plusSeconds(5);

    static final RampExpectation EXPECTED = new RampExpectation(ROOM, "sleep-1", STARTS, BigDecimal.ZERO);

    final MutableClock clock = new MutableClock();

    final StopSignal stop = new StopSignal();

    final Reads reads = new Reads();

    final List<Duration> waits = new ArrayList<>();

    final Settler settler = new Settler(reads, clock, (signal, delay) -> {
        waits.add(delay);
        clock.advance(delay);
    });

    /** A service that answers from scripts; the last entry of a script repeats. */
    final class Reads implements ServiceReads {

        final Deque<Optional<ServiceState>> states = new ArrayDeque<>();
        final Deque<CommandLookup> lookups = new ArrayDeque<>();
        final List<Duration> stateReads = new ArrayList<>();
        final List<Duration> commandReads = new ArrayList<>();
        Runnable onState = () -> { };
        Runnable onCommand = () -> { };

        @Override
        public Optional<ServiceState> state() {
            stateReads.add(clock.elapsed());
            onState.run();
            return states.size() > 1 ? states.poll() : states.peek();
        }

        @Override
        public CommandLookup command(String commandId) {
            assertThat(commandId).isEqualTo(ID);
            commandReads.add(clock.elapsed());
            onCommand.run();
            return lookups.size() > 1 ? lookups.poll() : lookups.peek();
        }
    }

    static ServiceState state(RampMember ramp) {
        return new ServiceState(Map.of(ROOM, new ResourceState(null, null, ramp)));
    }

    static RampMember ramp(String commandId, String key, BigDecimal to, Instant startAt) {
        return new RampMember(commandId, key, "linear", BigDecimal.TEN, to, null, null, 60_000, startAt, null, true,
            "running", 0, null, null);
    }

    static final ServiceState IDLE = state(null);

    static final ServiceState INSTALLED = state(ramp(OTHER, "sleep-1", new BigDecimal("0.00"), STARTS));

    static CommandOutcome outcome(String status) {
        return new CommandOutcome(ID, "ramp", status, null, null, null, null, null, null, null);
    }

    static CommandLookup found(String status) {
        return new CommandLookup.Found(outcome(status));
    }

    static CommandResult.Unknown unknown(String id) {
        return new CommandResult.Unknown("no-answer", id);
    }

    Settlement settle(String id, RampExpectation ramp) {
        return settler.settle(unknown(id), ROOM, ramp, MutableClock.START.plusSeconds(600), stop);
    }

    static List<Duration> seconds(int... values) {
        return java.util.Arrays.stream(values).mapToObj(Duration::ofSeconds).toList();
    }

    static ServiceState pending(String resource) {
        return new ServiceState(Map.of(resource, new ResourceState(null, OTHER, null)));
    }
}
