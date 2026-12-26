package org.gregochr.liminal.service.live;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.settings.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Builds a user's whole picture afresh. The sessions are in memory and are read last; what comes from the database is
 * given a second, and if it fails or is not there by then, what was last read of it is sent again, to every browser of
 * that user. So a database that is down or hanging never hides, or holds back, an alarm that is ringing.
 */
@Component
@Slf4j
public class StateAssembler {

    /** How long the database is waited for before the sessions are sent without its news. */
    static final Duration PATIENCE = Duration.ofSeconds(1);

    /** For how many users the last read is kept: the longest unused is forgotten first. */
    static final int KEPT = 256;

    private final Engine engine;
    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final SettingsService settings;
    private final Banners banners;
    private final Executor executor;
    private final Duration databaseWait;
    private final Map<Long, CompletableFuture<Stored>> reading = new ConcurrentHashMap<>();
    private final Map<Long, Stored> known = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Stored> eldest) {
            return size() > KEPT;
        }
    });

    /** Makes it. */
    @Autowired
    public StateAssembler(Engine engine, AlarmRepository alarms, AlarmSchedule schedule, SettingsService settings,
            Banners banners, Executor backgroundExecutor) {
        this(engine, alarms, schedule, settings, banners, backgroundExecutor, PATIENCE);
    }

    StateAssembler(Engine engine, AlarmRepository alarms, AlarmSchedule schedule, SettingsService settings,
            Banners banners, Executor executor, Duration patience) {
        this.executor = executor;
        this.databaseWait = patience;
        this.engine = engine;
        this.alarms = alarms;
        this.schedule = schedule;
        this.settings = settings;
        this.banners = banners;
    }

    /**
     * The picture now.
     *
     * @param userId the user
     */
    public LiveState build(long userId) {
        Stored stored = stored(userId);
        // What the engine says is never taken from last time.
        List<EngineSession> sessions = engine.sessions(userId);
        List<LiveState.Banner> wrong = new ArrayList<>(banners.stopFailed(engine.unstopped(userId)));
        wrong.addAll(stored.banners());
        return new LiveState(sleep(sessions), wakes(sessions), waiting(stored.snoozes(), sessions), wrong,
            stored.alarms());
    }

    /** What is stored may have changed: a read that is on its way, or done and not yet used, is out of date. */
    public void invalidate(long userId) {
        reading.remove(userId);
    }

    private record Stored(List<LiveState.Snooze> snoozes, List<LiveState.Banner> banners, String alarms) {

        static final Stored NOTHING = new Stored(List.of(), List.of(), null);
    }

    /** One read at a time for each user; one that is late is used by the next picture. */
    private Stored stored(long userId) {
        CompletableFuture<Stored> read = reading.computeIfAbsent(userId,
            id -> CompletableFuture.supplyAsync(() -> read(id), executor));
        try {
            Stored stored = read.get(databaseWait.toMillis(), TimeUnit.MILLISECONDS);
            keep(userId, read, stored);
            return stored;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            log.warn("The database is slow; the screens are sent what was last known — userId={}", userId);
        } catch (ExecutionException e) {
            reading.remove(userId, read);
            log.warn("The screens' stored parts could not be read — userId={}", userId, e);
        }
        return last(userId);
    }

    /** Kept only if nothing has changed since the read began, and in one step with that being looked at. */
    private void keep(long userId, CompletableFuture<Stored> read, Stored stored) {
        reading.computeIfPresent(userId, (id, current) -> {
            if (current != read) {
                return current;
            }
            known.put(id, stored);
            return null;
        });
    }

    private Stored last(long userId) {
        return known.getOrDefault(userId, Stored.NOTHING);
    }

    private Stored read(long userId) {
        Stored last = last(userId);
        List<Alarm> rows = orLast(() -> alarms.findByUserId(userId), null, "alarms");
        List<LiveState.Snooze> snoozes = rows == null ? last.snoozes()
            : orLast(() -> snoozes(rows), last.snoozes(), "snoozes");
        return new Stored(snoozes, orLast(() -> banners(userId), last.banners(), "banners"),
            rows == null ? last.alarms() : AlarmMark.of(rows));
    }

    /**
     * The snoozes still to ring. One whose wake is there at its time has rung: the schedule may hold it a moment
     * longer, and nothing says when it lets go.
     */
    private static List<LiveState.Snooze> waiting(List<LiveState.Snooze> snoozes, List<EngineSession> sessions) {
        return snoozes.stream().filter(snooze -> sessions.stream().noneMatch(session ->
            Long.valueOf(snooze.alarmId()).equals(session.alarmId())
                && !session.startedAt().isBefore(snooze.restartAt()))).toList();
    }

    private static <T> T orLast(Supplier<T> read, T last, String what) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            log.warn("The {} could not be read for the screens: {}", what, e.getClass().getSimpleName());
            return last;
        }
    }

    private static LiveState.Sleep sleep(List<EngineSession> sessions) {
        return sessions.stream().filter(session -> session.alarmId() == null)
            .max(Comparator.comparing(EngineSession::startedAt))
            .map(session -> new LiveState.Sleep(session.phase(), session.volume(), session.targetVolume(),
                session.startAt(), session.endAt()))
            .orElse(null);
    }

    private static List<LiveState.Wake> wakes(List<EngineSession> sessions) {
        BinaryOperator<EngineSession> newest =
            BinaryOperator.maxBy(Comparator.comparing(EngineSession::startedAt));
        Map<Long, EngineSession> byAlarm = sessions.stream().filter(session -> session.alarmId() != null)
            .collect(Collectors.toMap(EngineSession::alarmId, Function.identity(), newest, TreeMap::new));
        return byAlarm.values().stream()
            .map(session -> new LiveState.Wake(session.alarmId(), session.phase(), session.volume(),
                session.targetVolume(), session.startAt(), session.endAt()))
            .toList();
    }

    private List<LiveState.Snooze> snoozes(List<Alarm> rows) {
        return rows.stream().map(Alarm::getId).sorted()
            .flatMap(id -> schedule.snoozedUntil(id).map(at -> new LiveState.Snooze(id, at)).stream())
            .toList();
    }

    private List<LiveState.Banner> banners(long userId) {
        boolean alarmIsOn = !alarms.findByUserIdAndEnabledTrue(userId).isEmpty();
        return banners.of(userId, settings.get(userId), alarmIsOn);
    }
}
