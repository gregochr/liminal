package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.RampExpectation;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.Settlement;
import org.gregochr.liminal.homecontrol.Settler;
import org.gregochr.liminal.homecontrol.StopSignal;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Makes a session's calls: each is settled before anything follows it, and the stop mark is read after each. */
final class Calls {

    /** How long settling one command may take: the 30 s it may run, and time queued behind another. */
    static final Duration SETTLE_LIMIT = Duration.ofSeconds(90);

    private final SessionPorts ports;

    Calls(SessionPorts ports) {
        this.ports = ports;
    }

    Instant now() {
        return ports.clock().instant();
    }

    SessionPorts ports() {
        return ports;
    }

    /** Waits, returning false if the session ended before or during the wait. */
    boolean rest(Session session, Duration delay) {
        await(session, session.ended(), delay);
        return !session.over();
    }

    /** Waits between a stop's calls, unless the session is dropped. */
    void hold(Session session, Duration delay) {
        await(session, session.quiet(), delay);
    }

    /** Nothing here interrupts a thread; whoever does is shutting down, so the session sends nothing more. */
    private void await(Session session, StopSignal signal, Duration delay) {
        try {
            ports.pause().await(signal, delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            session.drop();
        }
    }

    Reply send(Session session, ServiceReads reads, String resource, Supplier<CommandResult> call) {
        CommandResult result = call.get();
        if (session.over()) {
            return Reply.ENDED;
        }
        return switch (result) {
            case CommandResult.Done done -> Reply.DONE;
            case CommandResult.NotApplied notApplied -> Reply.failed(notApplied.reason());
            case CommandResult.Refused refused -> Reply.failed(refused.reason());
            case CommandResult.Unknown unknown -> settled(session, settle(session, reads,
                new RampExpectation(resource, "", null, BigDecimal.ZERO), unknown, null));
        };
    }

    /** Settles an unknown; with an expectation, a ramp counts as done as soon as it is installed. */
    Settlement settle(Session session, ServiceReads reads, RampExpectation where, CommandResult.Unknown unknown,
            RampExpectation ramp) {
        return new Settler(reads, ports.clock(), ports.pause()).settle(unknown, where.resource(), ramp,
            now().plus(SETTLE_LIMIT), session.ended());
    }

    private Reply settled(Session session, Settlement settlement) {
        if (session.over()) {
            return Reply.ENDED;
        }
        if (settlement instanceof Settlement.Ended ended) {
            return ofOutcome(ended);
        }
        return settlement instanceof Settlement.TimedOut ? Reply.UNSURE : Reply.ENDED;
    }

    private static Reply ofOutcome(Settlement.Ended ended) {
        if (ended.outcome() == null) {
            return Reply.UNSURE;
        }
        return "succeeded".equals(ended.outcome().status())
            ? Reply.DONE : Reply.failed(ended.outcome().status());
    }
}
