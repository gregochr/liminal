package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.RampExpectation;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.Settlement;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/** One fade of a session: what is known of it, and how it is put in place. */
final class Ramp {

    private static final Duration RETRY = Duration.ofSeconds(15);

    private final Session session;
    private final Calls calls;
    private final RampSide side;
    private final String key;
    private RampMember last;
    private String commandId;
    private String epoch;
    private Instant end;

    Ramp(Session session, Calls calls, RampSide side, String key) {
        this.session = session;
        this.calls = calls;
        this.side = side;
        this.key = key;
    }

    RampSide side() {
        return side;
    }

    /** The id of the command that runs it, or null if that is not known. */
    String commandId() {
        return commandId;
    }

    /** The run of the service it was put in place in, or null if that is not known yet. */
    String epoch() {
        return epoch;
    }

    void epoch(String current) {
        epoch = current;
    }

    /** When it is due to end. */
    Instant end() {
        return end;
    }

    void endsAt(Instant when) {
        end = when;
    }

    Optional<RampMember> ours(Optional<ResourceState> resource) {
        return resource.map(ResourceState::ramp).filter(ramp -> key.equals(ramp.rampKey()));
    }

    /** Takes what a state shows of it. */
    void seen(RampMember member, String current) {
        last = member;
        commandId = member.commandId();
        epoch = current;
        if (member.endAt() != null) {
            end = member.endAt();
        }
    }

    /**
     * Posts it until it is installed, the deadline passes or the session ends.
     *
     * @param request what to post, asked for on each try
     * @param until the last moment to try again
     * @return whether it is installed
     */
    boolean install(Supplier<RampRequest> request, Instant until) {
        do {
            if (alreadyThere() || !session.over() && post(request.get())) {
                return true;
            }
        } while (calls.now().isBefore(until) && calls.rest(session, RETRY));
        return false;
    }

    /** What is left of it, to post again: the member as it was last seen, or else the rest of the time. */
    RampRequest remaining(RampRequest first) {
        if (last == null) {
            long left = Math.max(1000, Duration.between(calls.now(), end).toMillis());
            return new RampRequest(key, first.curve(), first.from(), first.to(), first.mirekFrom(), first.mirekTo(),
                left, null, first.thenOff());
        }
        return new RampRequest(key, last.curve(), last.from(), last.to(), last.mirekFrom(), last.mirekTo(),
            last.durationMs(), last.startAt(), last.thenOff());
    }

    private boolean alreadyThere() {
        String current = side.followed().epoch();
        Optional<RampMember> member = side.reads().state().flatMap(state -> ours(state.resource(side.resource())));
        member.ifPresent(found -> seen(found, current));
        return member.isPresent() && !session.over();
    }

    private boolean post(RampRequest request) {
        String current = side.followed().epoch();
        CommandResult result = side.post(request);
        if (session.over()) {
            return false;
        }
        return switch (result) {
            case CommandResult.Done done -> installed(done.commandId(), current);
            case CommandResult.Unknown unknown -> settled(request, unknown, current);
            case CommandResult.NotApplied notApplied -> false;
            case CommandResult.Refused refused -> false;
        };
    }

    private boolean settled(RampRequest request, CommandResult.Unknown unknown, String current) {
        RampExpectation expected = RampExpectation.of(side.resource(), request);
        Settlement settlement = calls.settle(session, side.reads(), expected, unknown, expected);
        return !session.over() && settlement instanceof Settlement.Installed found
            && installed(found.commandId(), current);
    }

    private boolean installed(String id, String current) {
        commandId = id;
        epoch = current;
        last = null;
        return true;
    }
}
