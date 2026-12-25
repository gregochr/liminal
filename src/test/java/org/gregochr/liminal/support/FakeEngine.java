package org.gregochr.liminal.support;

import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.engine.SleepOrder;
import org.gregochr.liminal.session.StopOutcome;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

/** An engine that plays nothing and remembers what it was asked. */
public class FakeEngine implements Engine {

    /** One firing handed over. */
    public record Firing(long alarmId, long userId, Instant due, CompletableFuture<FiringResult> settled) {
    }

    public final LinkedBlockingQueue<Firing> firings = new LinkedBlockingQueue<>();
    public final List<String> calls = new CopyOnWriteArrayList<>();
    public final List<SleepOrder> sleeps = new ArrayList<>();
    public final Map<Long, List<EngineSession>> sessions = new ConcurrentHashMap<>();
    public final Map<Long, List<String>> unstopped = new ConcurrentHashMap<>();
    public volatile boolean settleAtOnce = true;
    public volatile CompletableFuture<StopOutcome> outcome = CompletableFuture.completedFuture(StopOutcome.QUIET);
    /** What the next stops say, before {@link #outcome} is said again. */
    public final Queue<CompletableFuture<StopOutcome>> outcomes = new ConcurrentLinkedQueue<>();
    public volatile RuntimeException failure;
    public volatile boolean loaded = true;

    @Override
    public boolean loaded() {
        return loaded;
    }

    public static EngineSession wake(long alarmId, SessionPhase phase) {
        return new EngineSession(alarmId, Instant.parse("2026-03-02T07:00:00Z"), phase, 10, 40, null, null);
    }

    public static EngineSession sleep(SessionPhase phase) {
        return new EngineSession(null, Instant.parse("2026-03-02T22:00:00Z"), phase, 20, null, null, null);
    }

    @Override
    public CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant due) {
        fail();
        CompletableFuture<FiringResult> settled = settleAtOnce
            ? CompletableFuture.completedFuture(FiringResult.SAVED)
            : new CompletableFuture<>();
        calls.add("fire " + alarmId);
        firings.add(new Firing(alarmId, userId, due, settled));
        return settled;
    }

    @Override
    public CompletableFuture<StopOutcome> stopWake(long userId, long alarmId) {
        calls.add("stopWake " + alarmId);
        CompletableFuture<StopOutcome> next = outcomes.poll();
        return next == null ? outcome : next;
    }

    @Override
    public void startSleep(SleepOrder order) {
        sleeps.add(order);
    }

    @Override
    public CompletableFuture<StopOutcome> stopSleep(long userId) {
        calls.add("stopSleep " + userId);
        return outcome;
    }

    @Override
    public List<EngineSession> sessions(long userId) {
        fail();
        return sessions.getOrDefault(userId, List.of());
    }

    @Override
    public List<String> unstopped(long userId) {
        return unstopped.getOrDefault(userId, List.of());
    }

    @Override
    public void resume() {
        calls.add("resume");
        fail();
    }

    @Override
    public void shutdown() {
        calls.add("shutdown");
    }

    private void fail() {
        if (failure != null) {
            throw failure;
        }
    }
}
