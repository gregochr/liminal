package org.gregochr.liminal.homecontrol;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Settles an {@link CommandResult.Unknown} before anything is sent again (STEP-9G 3.1). With a command id the command
 * is read until it has ended; without one the 30 s a command may run are waited out. Then a fresh state is read. The
 * service counts those 30 s from when a command starts running, after any time in the resource's queue, so a command
 * not known to have ended is also waited for until the fresh state shows nothing pending on the resource. A command
 * whose answer already said it had ended needs no wait. A ramp is settled as soon as a fresh state shows it installed,
 * because its command runs for the whole fade.
 */
public final class Settler {

    /** How long a command may run at a service, its own limit. */
    static final Duration COMMAND_LIMIT = Duration.ofSeconds(30);

    /** How often an unsettled command is looked at again. */
    static final Duration POLL = Duration.ofSeconds(1);

    private final ServiceReads service;
    private final Clock clock;
    private final Pause pause;

    /**
     * A settler for one service.
     *
     * @param service where to read
     * @param clock the time
     * @param pause how to wait
     */
    public Settler(ServiceReads service, Clock clock, Pause pause) {
        this.service = service;
        this.clock = clock;
        this.pause = pause;
    }

    /**
     * Settles a command. It blocks, and gives up as soon as the signal stops it or the thread is interrupted; the
     * interrupt is kept.
     *
     * @param unknown the result to settle
     * @param resource the resource path the command was sent to, such as {@code rooms/lounge}
     * @param ramp what was posted, if it was a ramp, else null
     * @param deadline when the caller stops caring
     * @param stop the caller's signal
     * @return the settlement
     */
    public Settlement settle(CommandResult.Unknown unknown, String resource, RampExpectation ramp, Instant deadline,
            StopSignal stop) {
        try {
            return new Attempt(unknown, Objects.requireNonNull(resource, "resource"), ramp, deadline, stop).run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Settlement.Stopped();
        }
    }

    /** One settling: its state is what has been learned so far. */
    private final class Attempt {

        private final String commandId;
        private final String resource;
        private final RampExpectation ramp;
        private final Instant deadline;
        private final StopSignal stop;
        private final Instant cannotRunAfter = clock.instant().plus(COMMAND_LIMIT);
        private boolean askById;
        private boolean over;
        private boolean knownEnded;
        private CommandOutcome outcome;

        Attempt(CommandResult.Unknown unknown, String resource, RampExpectation ramp, Instant deadline,
                StopSignal stop) {
            this.commandId = unknown.commandId();
            this.resource = resource;
            this.ramp = ramp;
            this.deadline = deadline;
            this.stop = stop;
            this.over = unknown.ended();
            this.knownEnded = unknown.ended();
            this.askById = commandId != null;
        }

        Settlement run() throws InterruptedException {
            while (true) {
                Settlement settled = step();
                if (stopped()) {
                    return new Settlement.Stopped();
                }
                if (settled != null) {
                    return settled;
                }
                if (!clock.instant().isBefore(deadline)) {
                    return new Settlement.TimedOut();
                }
                pause.await(stop, nextWait());
                if (stopped()) {
                    return new Settlement.Stopped();
                }
            }
        }

        /** One look; null if the command is still unsettled. */
        private Settlement step() {
            if (stopped()) {
                return null;
            }
            if (ramp != null) {
                Optional<ServiceState> state = service.state();
                if (state.filter(fresh -> ramp.installedIn(fresh, commandId)).isPresent()) {
                    return new Settlement.Installed(commandId);
                }
            }
            if (stopped()) {
                return null;
            }
            if (!over) {
                over = askById ? endedById() : !clock.instant().isBefore(cannotRunAfter);
            }
            if (!over || stopped()) {
                return null;
            }
            return service.state().map(this::ended).orElse(null);
        }

        private Settlement ended(ServiceState state) {
            if (ramp != null && ramp.installedIn(state, commandId)) {
                return new Settlement.Installed(commandId);
            }
            boolean pending = state.resource(resource).map(ResourceState::pendingCommandId).isPresent();
            return !knownEnded && pending ? null : new Settlement.Ended(outcome, state);
        }

        private boolean endedById() {
            CommandLookup lookup = service.command(commandId);
            if (lookup instanceof CommandLookup.Found found && found.outcome().ended()) {
                outcome = found.outcome();
                knownEnded = true;
                return true;
            }
            if (lookup instanceof CommandLookup.NotFound) {
                // Expired, or forgotten by a restart: fall back to the wait that needs no id.
                askById = false;
                return !clock.instant().isBefore(cannotRunAfter);
            }
            return false;
        }

        /** The poll interval, cut short so the 30 s and the deadline are met exactly. */
        private Duration nextWait() {
            Instant now = clock.instant();
            Duration wait = POLL;
            if (!askById && !over) {
                wait = shorter(wait, Duration.between(now, cannotRunAfter));
            }
            return shorter(wait, Duration.between(now, deadline));
        }

        private Duration shorter(Duration wait, Duration until) {
            return until.isPositive() && until.compareTo(wait) < 0 ? until : wait;
        }

        private boolean stopped() {
            return stop.stopped() || Thread.currentThread().isInterrupted();
        }
    }
}
