package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandOutcome;
import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampExpectation;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.Settlement;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One fade on one resource, advanced a tick at a time: whoever drives it can watch other things in between. It is
 * recognised by its key, so that a fade already running, after a restart of either side, is followed and not posted
 * again.
 */
final class Fade {

    static final Duration EVERY = Duration.ofSeconds(5);

    static final Duration RETRY = Duration.ofSeconds(15);

    private static final Duration FORGOTTEN = Duration.ofSeconds(90);

    private static final Duration LOOK = Duration.ofSeconds(30);

    private static final Duration LATE = Duration.ofSeconds(10);

    private static final int TELL_AFTER = 5;

    /** How far a light may be from where its fade was last seen, and still be as the fade left it. */
    static final int LEEWAY = 2;

    /** Where a fade stands. */
    enum Status {
        /** It is not in place; it is posted when it may be. */
        PENDING,
        /** It is running, or nothing says otherwise. */
        RUNNING,
        /** It ran to its end. */
        SUCCEEDED,
        /** Somebody or something else has the resource now. */
        TAKEN,
        /** The music was paused. */
        PAUSED,
        /** It ended for no good reason, again after being posted again, and is given up. */
        BROKEN;

        /** Whether there is nothing more to follow, and nothing more to send: it ran out, or was taken. */
        boolean settled() {
            return this == SUCCEEDED || this == TAKEN || this == PAUSED;
        }
    }

    /**
     * What a fade runs on.
     *
     * @param what names it to the user
     * @param name the room or light as the session's state names it
     * @param reads its service
     * @param followed what the follower last heard
     * @param resource the resource's path
     * @param post posts the fade
     * @param handled whether an outside change there is a person's, as at a light switch
     * @param observe keeps the levels the fade is at, from a state
     */
    record Target(String what, String name, ServiceReads reads, Supplier<FollowedState> followed, String resource,
            Function<RampRequest, CommandResult> post, boolean handled,
            Consumer<Function<String, Optional<ResourceState>>> observe) {
    }

    private final Session session;
    private final Calls calls;
    private final Target target;
    private final RampRequest request;
    private final Instant started;
    private Instant pendingSince;
    private boolean toldUnposted;
    private RampMember member;
    private Reported reported;
    private boolean installed;
    private boolean reposted;
    private boolean givenUp;
    private boolean struggling;
    private String commandId;
    private String epoch;
    private String pausedBy;
    private Instant nextTry = Instant.MIN;
    private Instant forgottenSince;
    private Instant lookedAt = Instant.MIN;
    private Instant heard;
    private ServiceState fresh;

    Fade(Session session, Calls calls, Target target, RampRequest request, Instant started) {
        this.session = session;
        this.calls = calls;
        this.target = target;
        this.request = request;
        this.started = started;
        this.heard = calls.tick();
    }

    Target target() {
        return target;
    }

    /** Whether it has been seen or accepted as running, and not since lost to a restart. */
    boolean installed() {
        return installed;
    }

    /** What was last seen of it, or null. */
    RampMember member() {
        return member;
    }

    /** The resource as it was when the fade was last seen on it. */
    Reported reported() {
        return reported;
    }

    /** The command that paused it, if the service named one: then a person or a client did it. */
    String pausedBy() {
        return pausedBy;
    }

    /** How long since the service was last read, reading it now if that was a while ago. */
    Duration unheard() {
        look();
        return calls.since(heard);
    }

    /** Says, once, that it could not be posted for this long. */
    void tellIfUnposted(Duration limit, String body) {
        if (!toldUnposted && pendingSince != null && calls.since(pendingSince).compareTo(limit) >= 0) {
            toldUnposted = true;
            session.alertAbout(target.name(), "Fade did not start", body);
        }
    }

    /** Whether nothing can be seen of it running: never posted, lost or given up. */
    boolean unseen() {
        return givenUp || !installed || member == null;
    }

    /**
     * Takes it one step on.
     *
     * @param mayPost whether it may be posted now, asked only when it is about to be
     */
    Status tick(BooleanSupplier mayPost) {
        if (givenUp) {
            return Status.BROKEN;
        }
        if (!installed) {
            return posting(mayPost);
        }
        FollowedState view = target.followed().get();
        Function<String, Optional<ResourceState>> latest = latest(view);
        Optional<ResourceState> shown = latest.apply(target.resource());
        Optional<RampMember> ours = ours(shown);
        epoch = epoch == null ? view.epoch() : epoch;
        if (ours.isPresent()) {
            seen(ours.get(), shown.map(ResourceState::reported).orElse(null));
            target.observe().accept(latest);
            epoch = view.epoch();
            return Status.RUNNING;
        }
        if (!Objects.equals(epoch, view.epoch())) {
            installed = false;
            nextTry = Instant.MIN;
            return Status.PENDING;
        }
        Status status = lookUp();
        if (status == Status.SUCCEEDED || status == Status.BROKEN) {
            // The levels it left are read now: the last tick may be a step behind.
            Calls.readable(target.reads(), List.of(target.resource()))
                .ifPresent(state -> target.observe().accept(state::resource));
        }
        return status == Status.BROKEN ? broke() : status;
    }

    /** The first time, it is posted again after a short wait; the second is the last. */
    private Status broke() {
        if (reposted) {
            givenUp = true;
            return Status.BROKEN;
        }
        reposted = true;
        installed = false;
        nextTry = calls.tick().plus(RETRY);
        return Status.PENDING;
    }

    private Status posting(BooleanSupplier mayPost) {
        Status status = install(mayPost);
        if (status != Status.PENDING) {
            pendingSince = null;
            return status;
        }
        pendingSince = pendingSince == null ? calls.tick() : pendingSince;
        return status;
    }

    private Function<String, Optional<ResourceState>> latest(FollowedState view) {
        if (member != null && mayBeOver(member)) {
            look();
            if (fresh != null) {
                return fresh::resource;
            }
        }
        return view::resource;
    }

    /** Whether its end has passed. One whose end cannot be told may be over, never running for ever. */
    private boolean mayBeOver(RampMember ramp) {
        Instant end = ramp.endAt();
        if (end == null && ramp.startAt() != null && ramp.durationMs() > 0) {
            end = ramp.startAt().plusMillis(ramp.durationMs());
        }
        return end == null || calls.now().isAfter(end);
    }

    /** The service is read now and then: what the follower holds goes stale when the service does. */
    private void look() {
        if (calls.since(lookedAt).compareTo(LOOK) >= 0) {
            lookedAt = calls.tick();
            fresh = Calls.readable(target.reads(), List.of(target.resource())).orElse(null);
            if (fresh != null) {
                heard = calls.tick();
            }
        }
    }

    private Status lookUp() {
        CommandLookup lookup = target.reads().command(commandId);
        if (lookup instanceof CommandLookup.Found found && found.outcome().ended()) {
            return ended(found.outcome());
        }
        if (!(lookup instanceof CommandLookup.NotFound)) {
            forgottenSince = null;
            return Status.RUNNING;
        }
        // Nobody knows the command and no state shows the fade. The follower may not yet have seen a restart.
        if (forgottenSince == null) {
            forgottenSince = calls.tick();
        }
        return calls.since(forgottenSince).compareTo(FORGOTTEN) < 0 ? Status.RUNNING : Status.BROKEN;
    }

    private Status ended(CommandOutcome outcome) {
        if ("succeeded".equals(outcome.status())) {
            return Status.SUCCEEDED;
        }
        String reason = String.valueOf(outcome.cancelReason());
        if (!"cancelled".equals(outcome.status())) {
            return Status.BROKEN;
        }
        if ("paused".equals(reason)) {
            pausedBy = outcome.byCommandId();
            return Status.PAUSED;
        }
        return Gap.byOthers(reason, target.handled()) ? Status.TAKEN : Status.BROKEN;
    }

    private Optional<RampMember> ours(Optional<ResourceState> resource) {
        return resource.map(ResourceState::ramp).filter(this::isOurs);
    }

    /** By its key; one whose key cannot be read is ours if it is the command noted for this fade. */
    private boolean isOurs(RampMember ramp) {
        if (ramp.rampKey() != null) {
            return request.rampKey().equals(ramp.rampKey());
        }
        return ramp.commandId() != null && ramp.commandId().equals(session.note(target.name()).commandId());
    }

    private void seen(RampMember ramp, Reported now) {
        member = ramp;
        reported = now;
        // Without an id that can be read, the one already known stands: with none, nothing could be asked about it.
        String id = ramp.commandId() == null ? session.note(target.name()).commandId() : ramp.commandId();
        commandId = id;
        forgottenSince = null;
        // One that cannot be reckoned from is not kept over what is.
        session.note(target.name(), note -> note.posted(reckonable(ramp) ? asSeen(ramp) : note.ramp(), id,
            target.followed().get().epoch()));
        if (ramp.failures() >= TELL_AFTER && !struggling) {
            struggling = true;
            session.alertAbout(target.name(), "Fade struggling",
                "liminal is having trouble fading " + target.what() + ".");
        } else if (ramp.failures() == 0 && struggling) {
            struggling = false;
            session.alertAbout(target.name(), "Fade recovered", "liminal is fading " + target.what() + " again.");
        }
    }

    /** Follows the ramp that runs, or posts one, unless what became of the last one says to leave it. */
    private Status install(BooleanSupplier mayPost) {
        if (calls.tick().isBefore(nextTry)) {
            return Status.PENDING;
        }
        nextTry = calls.tick().plus(RETRY);
        Optional<ServiceState> fresh = Calls.readable(target.reads(), List.of(target.resource()));
        if (fresh.isEmpty()) {
            return Status.PENDING;
        }
        heard = calls.tick();
        String current = target.followed().get().epoch();
        Optional<ResourceState> shown = fresh.get().resource(target.resource());
        Optional<RampMember> running = ours(shown);
        if (running.isPresent()) {
            seen(running.get(), shown.map(ResourceState::reported).orElse(null));
            installed(commandId, current);
            return Status.RUNNING;
        }
        return absent(shown, current, mayPost);
    }

    /** Nothing of ours runs: what became of the last ramp says whether another is to be posted. */
    private Status absent(Optional<ResourceState> shown, String current, BooleanSupplier mayPost) {
        ServiceKind service = target.handled() ? ServiceKind.HUE : ServiceKind.SONOS;
        Gap gap = Gap.of(session, target.name(), target.reads(), service);
        if (gap == Gap.UNREAD) {
            return Status.PENDING;
        }
        if (gap == Gap.OVER || target.handled() && moved(shown)) {
            return Status.TAKEN;
        }
        // Nothing is sent for a light whose fade the service finished.
        if (gap == Gap.DONE && target.handled()) {
            return Status.SUCCEEDED;
        }
        return mayPost.getAsBoolean() && post(current) ? Status.RUNNING : Status.PENDING;
    }

    /** Whether a light that had a fade is no longer where that fade was last seen: somebody has acted. */
    private boolean moved(Optional<ResourceState> shown) {
        Note note = session.note(target.name());
        Optional<Integer> level = Kept.level(shown);
        return note.commandId() != null && note.level() != null
            && level.filter(now -> Math.abs(now - note.level()) > LEEWAY).isPresent();
    }

    private boolean post(String current) {
        Optional<RampRequest> standing = standing();
        if (standing.isEmpty()) {
            return false;
        }
        RampRequest now = standing.get();
        Optional<CommandResult> result = calls.guarded(target.name(), () -> target.post().apply(now));
        if (result.isEmpty()) {
            return false;
        }
        String id = null;
        if (result.get() instanceof CommandResult.Done done) {
            id = done.commandId();
        } else if (result.get() instanceof CommandResult.Unknown unknown) {
            RampExpectation expected = RampExpectation.of(target.resource(), now);
            if (calls.settle(target.reads(), target.resource(), unknown, expected)
                    instanceof Settlement.Installed found) {
                id = found.commandId();
            }
        }
        if (id == null) {
            return false;
        }
        String posted = id;
        // Kept at once: whatever interrupts, what became of it can be asked.
        RampRequest asPosted = now.startAt() != null ? now : new RampRequest(now.rampKey(), now.curve(), now.from(),
            now.to(), now.mirekFrom(), now.mirekTo(), now.durationMs(), calls.now(), now.thenOff());
        session.note(target.name(), note -> note.posted(asPosted, posted, current));
        installed(id, current);
        return true;
    }

    /** Whether its length, start and target can all be read: without them nothing can be worked out from it. */
    private static boolean reckonable(RampMember ramp) {
        return ramp.durationMs() > 0 && ramp.startAt() != null && ramp.to() != null;
    }

    /**
     * What was seen, as a ramp to post. The key, curve and end action are as asked: they are liminal's own. The colour
     * temperatures go together or not at all, as the service takes them.
     */
    private RampRequest asSeen(RampMember ramp) {
        boolean warmth = ramp.mirekFrom() != null && ramp.mirekTo() != null;
        return new RampRequest(request.rampKey(), request.curve(), ramp.from(), ramp.to(),
            warmth ? ramp.mirekFrom() : null, warmth ? ramp.mirekTo() : null, ramp.durationMs(), ramp.startAt(),
            request.thenOff());
    }

    /**
     * The fade as it would stand now: as it was last seen, by this run or one before it, with any nudges. One never
     * seen and posted late goes from when it should have started; where it has no level to start from, which a past
     * start needs, it goes from the level there is now, for the time left, or not at all once there is none.
     */
    private Optional<RampRequest> standing() {
        RampRequest kept = member != null && reckonable(member) ? asSeen(member) : session.note(target.name()).ramp();
        // A start in the past needs where it started from.
        if (kept != null && (kept.from() != null || kept.startAt() == null)) {
            return Optional.of(kept);
        }
        Duration gone = Duration.between(started, calls.now());
        return gone.compareTo(LATE) <= 0 ? Optional.of(request) : late(gone.toMillis());
    }

    private Optional<RampRequest> late(long gone) {
        if (request.from() != null) {
            return Optional.of(new RampRequest(request.rampKey(), request.curve(), request.from(), request.to(),
                request.mirekFrom(), request.mirekTo(), request.durationMs(), started, request.thenOff()));
        }
        long left = request.durationMs() - gone;
        if (left <= 0) {
            return Optional.empty();
        }
        Integer mirek = request.mirekFrom() == null ? null : (int) (request.mirekFrom()
            + (request.mirekTo() - request.mirekFrom()) * gone / request.durationMs());
        return Optional.of(new RampRequest(request.rampKey(), request.curve(), null, request.to(), mirek,
            request.mirekTo(), left, null, request.thenOff()));
    }

    private void installed(String id, String current) {
        commandId = id;
        epoch = current;
        installed = true;
        forgottenSince = null;
    }
}
