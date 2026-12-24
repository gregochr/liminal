package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.RampExpectation;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.Settlement;
import org.gregochr.liminal.homecontrol.Settler;
import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A session's waits and calls. A call is only made while the session may still act on its room or light, is marked
 * while it is on the wire, and is settled before anything follows it.
 */
final class Calls {

    /** How long settling one command may take: the 30 s it may run, and time queued behind another. */
    static final Duration SETTLE_LIMIT = Duration.ofSeconds(90);

    /** How long a newer session waits for an older one's call to a room it took. */
    static final Duration HANDOVER = Duration.ofSeconds(15);

    private final Session session;

    Calls(Session session) {
        this.session = session;
    }

    SessionPorts ports() {
        return session.ports();
    }

    Instant now() {
        return session.ports().now();
    }

    Instant tick() {
        return session.ports().tick();
    }

    /** How long it has been since a point on the monotonic scale. */
    Duration since(Instant tick) {
        return Duration.between(tick, tick());
    }

    /** Waits, returning false once there is nothing left for any part to do. */
    boolean rest(Duration delay) {
        await(session.halt(), delay);
        return !session.halt().stopped();
    }

    /** Waits for a signal, returning false if the thread was interrupted, which only a shutdown does. */
    boolean await(StopSignal signal, Duration delay) {
        try {
            session.ports().pause().await(signal, delay);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            session.drop();
            return false;
        }
    }

    /**
     * Sends a command for a room or a light.
     *
     * @param what the room or light, as the state names it
     * @param reads its service
     * @param resource the resource path it is posted to
     * @param call the call
     * @return what it came to; {@code ENDED} if the session may no longer act on it
     */
    Reply send(String what, ServiceReads reads, String resource, Supplier<CommandResult> call) {
        Optional<CommandResult> result = guarded(what, call);
        if (result.isEmpty() || !session.state().mayAct(what)) {
            return Reply.ENDED;
        }
        CommandResult answer = result.get();
        if (answer instanceof CommandResult.Done done) {
            return Reply.done(done.commandId());
        }
        if (answer instanceof CommandResult.NotApplied notApplied) {
            return Reply.failed(notApplied.reason());
        }
        if (answer instanceof CommandResult.Refused refused) {
            return Reply.failed(refused.reason());
        }
        CommandResult.Unknown unknown = (CommandResult.Unknown) answer;
        return settled(what, settle(reads, resource, unknown, null));
    }

    /**
     * Makes one call, marked while it is on the wire, after any older session's call there has returned.
     *
     * @return the answer, or empty if the session may no longer act on it
     */
    Optional<CommandResult> guarded(String what, Supplier<CommandResult> call) {
        handOver(what);
        StopSignal returns = new StopSignal();
        if (!session.change(now -> now.mayAct(what) ? now.calling(what, returns) : now).mayAct(what)) {
            return Optional.empty();
        }
        try {
            return Optional.of(call.get());
        } finally {
            session.change(now -> now.returned(what, returns));
            returns.stop();
        }
    }

    /** Waits, for no longer than the handover, for older sessions' calls there to come back. */
    private void handOver(String what) {
        for (Session older : session.predecessors()) {
            StopSignal returns = older.state().inFlight().get(what);
            if (returns != null) {
                await(returns, HANDOVER);
                session.predecessors().remove(older);
            }
        }
    }

    /** Settles an unknown; with an expectation, a ramp counts as done as soon as it is installed. */
    Settlement settle(ServiceReads reads, String resource, CommandResult.Unknown unknown, RampExpectation ramp) {
        Clock monotonic = new Ticks(session.ports());
        return new Settler(reads, monotonic, session.ports().pause()).settle(unknown, resource, ramp,
            monotonic.instant().plus(SETTLE_LIMIT), session.halt());
    }

    private Reply settled(String what, Settlement settlement) {
        if (!session.state().mayAct(what)) {
            return Reply.ENDED;
        }
        if (settlement instanceof Settlement.Ended ended) {
            if (ended.outcome() == null) {
                return Reply.UNSURE;
            }
            String status = ended.outcome().status();
            return "succeeded".equals(status) ? Reply.done(ended.outcome().commandId()) : Reply.failed(status);
        }
        return settlement instanceof Settlement.TimedOut ? Reply.UNSURE : Reply.ENDED;
    }

    /** A fresh state that lists this resource, or empty: a service just restarted lists none for a moment. */
    static Optional<ServiceState> readable(ServiceReads reads, List<String> resources) {
        return reads.state().filter(state -> resources.stream().anyMatch(path -> state.resource(path).isPresent()));
    }

    /** The monotonic scale as a clock, for the settling of an unknown. */
    private static final class Ticks extends Clock {

        private final SessionPorts ports;

        Ticks(SessionPorts ports) {
            this.ports = ports;
        }

        @Override
        public Instant instant() {
            return ports.tick();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
