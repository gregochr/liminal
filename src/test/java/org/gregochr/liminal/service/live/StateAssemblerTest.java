package org.gregochr.liminal.service.live;

import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StateAssemblerTest {

    private static final Instant EARLY = Instant.parse("2026-03-02T06:00:00Z");
    private static final Instant LATE = Instant.parse("2026-03-02T07:00:00Z");

    private final FakeEngine engine = new FakeEngine();
    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final AlarmSchedule schedule = mock(AlarmSchedule.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final Banners banners = mock(Banners.class);
    private final StateAssembler assembler = new StateAssembler(engine, alarms, schedule, settings, banners,
        Runnable::run);

    private static EngineSession session(Long alarmId, Instant startedAt, SessionPhase phase, int volume) {
        return new EngineSession(alarmId, startedAt, phase, volume, alarmId == null ? null : 40, startedAt, null);
    }

    @Test
    void buildsTheWholePictureWithOnlyTheNewestSessionOfEachKindAndAlarm() {
        engine.sessions.put(1L, List.of(session(9L, EARLY, SessionPhase.ENDED, 1),
            session(null, LATE, SessionPhase.RUNNING, 2), session(null, EARLY, SessionPhase.ENDED, 3),
            session(9L, LATE, SessionPhase.STARTING, 4), session(5L, EARLY, SessionPhase.STOPPING, 5)));
        when(alarms.findByUserId(1L)).thenReturn(List.of(Alarm.builder().id(9L).build(),
            Alarm.builder().id(5L).build()));
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        when(schedule.snoozedUntil(9)).thenReturn(Optional.empty());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(Alarm.builder().id(9L).build()));
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.NO_ALERTS, null));
        when(banners.of(1, view, true)).thenReturn(said);

        LiveState state = assembler.build(1, null);

        assertThat(state.sleep()).isEqualTo(new LiveState.Sleep(SessionPhase.RUNNING, 2, null, LATE, null));
        assertThat(state.wakes()).containsExactly(
            new LiveState.Wake(5, SessionPhase.STOPPING, 5, 40, EARLY, null),
            new LiveState.Wake(9, SessionPhase.STARTING, 4, 40, LATE, null));
        assertThat(state.snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
        assertThat(state.banners()).isEqualTo(said);
    }

    @Test
    void aDatabaseThatIsDownNeverHidesASessionAndKeepsTheRestAsLastSent() {
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
        when(alarms.findByUserId(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        LiveState previous = new LiveState(null, List.of(), List.of(new LiveState.Snooze(5, LATE)),
            List.of(new LiveState.Banner(BannerKind.NOT_SET_UP, null)));

        LiveState state = assembler.build(1, previous);
        LiveState first = assembler.build(1, null);

        assertThat(state.wakes()).hasSize(1);
        assertThat(state.sleep()).isNull();
        assertThat(state.snoozes()).isEqualTo(previous.snoozes());
        assertThat(state.banners()).isEqualTo(previous.banners());
        assertThat(first.snoozes()).isEmpty();
        assertThat(first.banners()).isEmpty();
    }

    @Test
    void aDatabaseThatHangsDoesNotHoldBackARingingAlarmAndItsAnswerIsUsedWhenItComes() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        List<Thread> readers = new CopyOnWriteArrayList<>();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(Alarm.builder().id(5L).build());
        });
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners, task -> {
            Thread reader = Thread.ofPlatform().daemon().unstarted(task);
            readers.add(reader);
            reader.start();
        }, Duration.ofMillis(50));
        LiveState previous = new LiveState(null, List.of(), List.of(new LiveState.Snooze(8, EARLY)), List.of());
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));

        LiveState first = waiting.build(1, previous);
        LiveState second = waiting.build(1, first);

        assertThat(first.wakes()).hasSize(1);
        assertThat(first.snoozes()).isEqualTo(previous.snoozes());
        assertThat(second.snoozes()).isEqualTo(previous.snoozes());
        assertThat(readers).hasSize(1);
        answer.countDown();
        readers.getFirst().join(5000);
        assertThat(waiting.build(1, second).snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
    }

    @Test
    void theSessionsAreReadAfterTheDatabaseAndAChangeThrowsAwayAnEarlierRead() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            if (reads.incrementAndGet() == 1) {
                assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            }
            engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
            return List.of();
        });
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners,
            task -> Thread.ofPlatform().daemon().start(task), Duration.ofMillis(50));
        waiting.build(1, null);

        waiting.invalidate(1);
        LiveState after = waiting.build(1, null);
        answer.countDown();

        assertThat(reads).hasValue(2);
        assertThat(after.wakes()).hasSize(1);
    }

    @Test
    void aReadThatDiesOrIsInterruptedStillSendsTheSessions() throws Exception {
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
        when(alarms.findByUserId(1L)).thenThrow(new StackOverflowError());

        assertThat(assembler.build(1, null).wakes()).hasSize(1);

        CountDownLatch release = new CountDownLatch(1);
        StateAssembler stuck = new StateAssembler(engine, alarms, schedule, settings, banners,
            task -> Thread.ofPlatform().daemon().start(() -> awaited(release)), Duration.ofSeconds(5));
        Thread.currentThread().interrupt();
        LiveState state = stuck.build(1, null);
        release.countDown();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(state.wakes()).hasSize(1);
    }

    private static void awaited(CountDownLatch release) {
        try {
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aStopThatGaveUpIsShownThoughTheDatabaseIsDownAndGoesAsSoonAsItIsNoLongerSo() {
        Banners real = new Banners(mock(Followers.class), mock(CatalogueService.class),
            mock(NotificationService.class));
        StateAssembler down = new StateAssembler(engine, alarms, schedule, settings, real, Runnable::run);
        when(alarms.findByUserId(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        LiveState previous = new LiveState(null, List.of(), List.of(),
            List.of(new LiveState.Banner(BannerKind.NOT_SET_UP, null)));
        engine.unstopped.put(1L, List.of("sonos:atrium"));

        LiveState failing = down.build(1, previous);

        assertThat(failing.banners()).containsExactly(new LiveState.Banner(BannerKind.STOP_FAILED, "atrium"),
            new LiveState.Banner(BannerKind.NOT_SET_UP, null));
        engine.unstopped.clear();
        assertThat(down.build(1, failing).banners())
            .containsExactly(new LiveState.Banner(BannerKind.NOT_SET_UP, null));
    }

    @Test
    void withNoAlarmOnTheSetUpIsNotAskedAfter() {
        when(alarms.findByUserId(1L)).thenReturn(List.of());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of());
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.SONOS_UNREACHABLE, null));
        when(banners.of(1, view, false)).thenReturn(said);

        assertThat(assembler.build(1, null).banners()).isEqualTo(said);
    }
}
