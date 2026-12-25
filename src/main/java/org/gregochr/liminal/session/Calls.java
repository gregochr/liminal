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
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A session's waits and calls. A call is only made while the session may still act on its room or light, is marked
 * while it is on the wire, and is settled before anything follows it.
 */
final class Calls {

    /** How long settling one command may take: the 30 s it may run, and time queued behind another. */
    static final Duration SETTLE_LIMIT = Duration.ofSeconds(90);

    /** How long a newer session waits for an older one's call to a room it took. */
    static final Duration HANDOVER_WAIT = Duration.ofSeconds(15);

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
        return send(Set.of(what), what, reads, resource, call);
    }

    /** As {@link #send(String, ServiceReads, String, Supplier)}, for a call that names more rooms than one. */
    Reply send(Set<String> whats, String what, ServiceReads reads, String resource, Supplier<CommandResult> call) {
        Optional<CommandResult> result = guarded(whats, now -> whats.stream().allMatch(now::mayAct), call);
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

    Optional<CommandResult> guarded(String what, Supplier<CommandResult> call) {
        return guarded(Set.of(what), now -> now.mayAct(what), call);
    }

    /** A stop's own call: it goes although the session is stopped, but never to a room or light no longer its own. */
    Optional<CommandResult> stopping(String what, Supplier<CommandResult> call) {
        return guarded(Set.of(what), now -> !now.dropped() && now.owns(what), call);
    }

    /**
     * The one way anything that changes a room or a light goes: after any older session's calls there have returned,
     * checked and marked in one step, and marked until it returns, under every room it names.
     *
     * @return the answer, or empty if the session may no longer make it
     */
    private Optional<CommandResult> guarded(Set<String> whats, Predicate<SessionState> may,
            Supplier<CommandResult> call) {
        handOver(whats);
        StopSignal returns = new StopSignal();
        if (!may.test(session.change(now -> may.test(now) ? now.calling(whats, returns) : now))) {
            return Optional.empty();
        }
        try {
            return Optional.of(call.get());
        } finally {
            session.change(now -> now.returned(returns));
            returns.stop();
        }
    }

    /** Waits, for no longer than the handover, for each older session's calls on these to come back. */
    void handOver(Set<String> whats) {
        for (Session older : session.predecessors()) {
            for (String what : whats) {
                for (StopSignal returns : older.state().calls(what)) {
                    // One that has had the whole handover is not waited for again.
                    if (!session.overdue().contains(returns) && await(returns, HANDOVER_WAIT) && !returns.stopped()) {
                        session.overdue().add(returns);
                    }
                }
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
