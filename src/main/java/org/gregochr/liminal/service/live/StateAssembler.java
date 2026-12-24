package org.gregochr.liminal.service.live;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.settings.SettingsService;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Builds a user's whole picture afresh. A part that cannot be read keeps what was last sent of it, so that a database
 * that is down never hides an alarm that is ringing.
 */
@Component
@Slf4j
public class StateAssembler {

    private final Engine engine;
    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final SettingsService settings;
    private final Banners banners;

    /** Makes it. */
    public StateAssembler(Engine engine, AlarmRepository alarms, AlarmSchedule schedule, SettingsService settings,
            Banners banners) {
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
     * @param previous what was last sent, or null
     */
    public LiveState build(long userId, LiveState previous) {
        LiveState last = previous == null ? new LiveState(null, List.of(), List.of(), List.of()) : previous;
        List<EngineSession> sessions = engine.sessions(userId);
        return new LiveState(sleep(sessions), wakes(sessions),
            orLast(() -> snoozes(userId), last.snoozes(), "snoozes"),
            orLast(() -> banners(userId), last.banners(), "banners"));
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

    private List<LiveState.Snooze> snoozes(long userId) {
        return alarms.findByUserId(userId).stream().map(Alarm::getId).sorted()
            .flatMap(id -> schedule.snoozedUntil(id).map(at -> new LiveState.Snooze(id, at)).stream())
            .toList();
    }

    private List<LiveState.Banner> banners(long userId) {
        boolean alarmIsOn = !alarms.findByUserIdAndEnabledTrue(userId).isEmpty();
        return banners.of(userId, settings.get(userId), alarmIsOn);
    }
}
