package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.session.Fired;
import org.gregochr.liminal.session.SessionEngine;
import org.gregochr.liminal.session.Shown;
import org.gregochr.liminal.session.SleepPlan;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.session.WakeRuns;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/** The app's view of the session engine. */
public class SessionEngineAdapter implements Engine {

    private final SessionEngine engine;
    private final WakeRuns wakes;
    private final EngineNews news;

    /** Makes it. */
    public SessionEngineAdapter(SessionEngine engine, WakeRuns wakes, EngineNews news) {
        this.engine = engine;
        this.wakes = wakes;
        this.news = news;
    }

    @Override
    public boolean loaded() {
        return engine.loaded();
    }

    @Override
    public CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant due) {
        CompletableFuture<FiringResult> result = wakes.fire(alarmId, userId, due)
            .thenApply(fired -> told(fired, userId, alarmId));
        news.changed(userId);
        return result;
    }

    /** A wake there is none of is told to the screens as well as pushed. */
    private FiringResult told(Fired fired, long userId, long alarmId) {
        if (fired == Fired.GIVEN_UP) {
            news.wakeFailed(userId, alarmId, "Your alarm could not be played.");
        }
        news.changed(userId);
        return switch (fired) {
            case SAVED -> FiringResult.SAVED;
            case CANCELLED -> FiringResult.CANCELLED;
            case UNSAVED, GIVEN_UP -> FiringResult.GIVEN_UP;
        };
    }

    @Override
    public CompletableFuture<StopOutcome> stopWake(long userId, long alarmId) {
        CompletableFuture<StopOutcome> outcome = wakes.stop(userId, alarmId);
        news.changed(userId);
        return outcome;
    }

    @Override
    public void startSleep(SleepOrder order) {
        SleepPlan plan = new SleepPlan(order.userId(), order.rooms(), order.favourite(),
            order.hueGroups().stream().map(HueGroup::parse).toList(), order.minutes(), order.curve());
        if (engine.startSleep(plan).isEmpty()) {
            throw new ConflictException("A sleep is already running.");
        }
    }

    @Override
    public CompletableFuture<StopOutcome> stopSleep(long userId) {
        CompletableFuture<StopOutcome> outcome = engine.stopSleep(userId);
        news.changed(userId);
        return outcome;
    }

    @Override
    public List<EngineSession> sessions(long userId) {
        // Firings first: one that becomes a session meanwhile is then seen twice, never not at all.
        Stream<EngineSession> starting = wakes.waking(userId).stream().map(waking -> new EngineSession(
            waking.alarmId(), waking.firedAt(), SessionPhase.STARTING, null, null, null, null));
        List<EngineSession> pending = starting.toList();
        return Stream.concat(pending.stream(), engine.shown(userId).stream().map(SessionEngineAdapter::session))
            .toList();
    }

    private static EngineSession session(Shown shown) {
        var view = shown.view();
        Long alarmId = switch (view.id().kind()) {
            case SLEEP -> null;
            case WAKE -> view.id().ownerId();
        };
        return new EngineSession(alarmId, shown.startedAt(), SessionPhase.valueOf(shown.progress().name()),
            view.volume(), shown.targetVolume(), view.startAt(), view.endAt());
    }

    @Override
    public List<String> unstopped(long userId) {
        return engine.unstopped(userId);
    }

    @Override
    public void resume() {
        engine.resume();
    }

    @Override
    public void shutdown() {
        wakes.close();
        engine.shutdown();
    }
}
