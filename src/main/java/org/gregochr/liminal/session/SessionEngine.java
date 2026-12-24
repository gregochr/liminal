package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.model.WakeRun;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/**
 * Starts, stops and takes up sessions. Nothing here waits for a service: each session's work is on its own threads.
 * A shutdown sends nothing, so deploying liminal never stops the music.
 */
public final class SessionEngine {

    /** How long after a wake's work is over a stop or a snooze still pauses the music it left playing. */
    static final Duration STILL_WAKING = Duration.ofHours(1);

    private final SessionPorts ports;
    private final Tell tell;
    private final Parts parts;
    private final Registry registry = new Registry();
    private final TakeUp takeUp;

    /**
     * Makes an engine.
     *
     * @param ports what it reaches the world through
     * @param alerts what tells the user
     * @param observer what hears how sessions go
     * @param plans where the input of a session taken up again comes from
     */
    public SessionEngine(SessionPorts ports, Alerts alerts, SessionObserver observer, SessionPlans plans) {
        this.ports = ports;
        this.tell = new Tell(alerts, observer);
        this.parts = new Parts(ports);
        this.takeUp = new TakeUp(registry, parts, plans, tell);
    }

    /**
     * Starts a sleep now, ending any session in its rooms.
     *
     * @param plan what to do
     * @return the session
     */
    public synchronized SessionId startSleep(SleepPlan plan) {
        return start(new Session(SessionId.sleep(plan.userId(), ports.clock().instant()), plan, tell), null,
            ignored -> { });
    }

    /**
     * Starts a wake, ending any session in its rooms.
     *
     * @param plan what to do
     * @param deadline when to give up getting going
     * @param started hears how getting going went
     * @return the session
     */
    synchronized SessionId startWake(WakePlan plan, Instant deadline, Consumer<WakeRun.Phase> started) {
        return start(new Session(SessionId.wake(plan.alarmId(), plan.firedAt()), plan, tell), deadline, started);
    }

    private SessionId start(Session session, Instant deadline, Consumer<WakeRun.Phase> started) {
        session.whenStarted(started);
        registry.add(session);
        tell.screens(screens -> screens.started(session.view()));
        parts.start(session, deadline);
        return session.id();
    }

    /**
     * Stops a user's sleep: pauses the music and turns the lights off.
     *
     * @param userId the user
     */
    public synchronized void stopSleep(long userId) {
        registry.of(SessionKind.SLEEP, userId).stream().filter(Session::working).forEach(this::stop);
    }

    /**
     * Stops or snoozes an alarm's wake: pauses the music and cancels the light fades, leaving the lights as they are.
     * After the wake's work is over, the music is paused only if it is still what the wake started.
     *
     * @param alarmId the alarm
     */
    public synchronized void stopWake(long alarmId) {
        registry.of(SessionKind.WAKE, alarmId).forEach(session -> {
            if (session.working()) {
                stop(session);
            } else {
                // Reading what the room is playing takes a call, which nothing here waits for.
                ports.spawner().spawn(session.id().musicKey() + " late stop", () -> {
                    if (stillPlaying(session)) {
                        stop(session);
                    }
                });
            }
        });
    }

    private void stop(Session session) {
        session.stop();
        parts.stop(session);
    }

    private boolean stillPlaying(Session session) {
        Instant finished = session.finishedAt();
        if (session.rooms().isEmpty() || finished == null
                || !ports.clock().instant().isBefore(finished.plus(STILL_WAKING))) {
            return false;
        }
        String coordinator = session.rooms().get(0);
        return ports.sonos().state().filter(state -> Rooms.playing(state, coordinator)
            && Rooms.grouped(state, coordinator, session.rooms())
            && session.plan().favourite().equals(
                Rooms.reported(state, coordinator).map(Reported::favourite).orElse(null)))
            .isPresent();
    }

    /**
     * Hears that a follower has a snapshot. The first one of each service that lists rooms is read for fades of
     * liminal's own, which become sessions again. Other clients' ramps are never touched.
     *
     * @param service the service
     */
    public synchronized void snapshot(ServiceKind service) {
        takeUp.read(service, ports.followed().apply(service));
    }

    /**
     * The sessions of a user that are doing something.
     *
     * @param userId the user
     * @return what to show of each
     */
    public synchronized List<SessionView> sessions(long userId) {
        return registry.all().stream()
            .filter(session -> session.plan().userId() == userId && session.working() && !session.over())
            .map(Session::view).toList();
    }

    /** Ends every session without sending anything. */
    public synchronized void shutdown() {
        registry.all().forEach(Session::drop);
    }
}
