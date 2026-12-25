package org.gregochr.liminal.service.live;

import java.util.concurrent.Executor;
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
import java.util.concurrent.CompletableFuture;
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

        LiveState state = assembler.build(1);

        assertThat(state.sleep()).isEqualTo(new LiveState.Sleep(SessionPhase.RUNNING, 2, null, LATE, null));
        assertThat(state.wakes()).containsExactly(
            new LiveState.Wake(5, SessionPhase.STOPPING, 5, 40, EARLY, null),
            new LiveState.Wake(9, SessionPhase.STARTING, 4, 40, LATE, null));
        assertThat(state.snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
        assertThat(state.banners()).isEqualTo(said);
    }

    private static Alarm alarm(long id) {
        return Alarm.builder().id(id).build();
    }

    private static DataAccessResourceFailureException down() {
        return new DataAccessResourceFailureException("down");
    }

    private void snoozed(long userId, long alarmId) {
        when(alarms.findByUserId(userId)).thenReturn(List.of(alarm(alarmId))).thenThrow(down());
        when(schedule.snoozedUntil(alarmId)).thenReturn(Optional.of(LATE));
    }

    @Test
    void aDatabaseThatIsDownNeverHidesASessionAndEveryBrowserKeepsTheRestAsLastRead() {
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
        snoozed(1, 5);
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(alarm(9))).thenThrow(down());
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.NOT_SET_UP, null));
        when(banners.of(1, null, true)).thenReturn(said);
        assembler.build(1);

        LiveState second = assembler.build(1);

        assertThat(second.wakes()).hasSize(1);
        assertThat(second.sleep()).isNull();
        assertThat(second.snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
        assertThat(second.banners()).isEqualTo(said);
        when(alarms.findByUserId(2L)).thenThrow(down());
        when(alarms.findByUserIdAndEnabledTrue(2L)).thenThrow(down());
        assertThat(assembler.build(2).snoozes()).isEmpty();
    }

    @Test
    void aDatabaseThatHangsDoesNotHoldBackARingingAlarmAndItsAnswerIsUsedWhenItComes() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        List<Thread> readers = new CopyOnWriteArrayList<>();
        AtomicInteger reads = new AtomicInteger();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            if (reads.incrementAndGet() == 1) {
                return List.of(alarm(8));
            }
            assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(alarm(5));
        });
        when(schedule.snoozedUntil(8)).thenReturn(Optional.of(EARLY));
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        AtomicInteger tasks = new AtomicInteger();
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners, task -> {
            // The first read is made at once, so that it cannot be late.
            if (tasks.incrementAndGet() == 1) {
                task.run();
                return;
            }
            Thread reader = Thread.ofPlatform().daemon().unstarted(task);
            readers.add(reader);
            reader.start();
        }, Duration.ofMillis(50));
        List<LiveState.Snooze> before = waiting.build(1).snoozes();
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));

        LiveState first = waiting.build(1);
        LiveState second = waiting.build(1);

        assertThat(before).containsExactly(new LiveState.Snooze(8, EARLY));
        assertThat(first.wakes()).hasSize(1);
        assertThat(first.snoozes()).isEqualTo(before);
        assertThat(second.snoozes()).isEqualTo(before);
        assertThat(readers).hasSize(1);
        answer.countDown();
        readers.getFirst().join(5000);
        assertThat(waiting.build(1).snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
    }

    @Test
    void whatWasBeingReadWhenSomethingChangedIsNotKeptForLater() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            if (reads.incrementAndGet() > 1) {
                throw down();
            }
            reading.countDown();
            assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(alarm(8));
        });
        when(schedule.snoozedUntil(8)).thenReturn(Optional.of(EARLY));
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners,
            task -> Thread.ofPlatform().daemon().start(task), Duration.ofSeconds(5));
        CompletableFuture<LiveState> under = CompletableFuture.supplyAsync(() -> waiting.build(1),
            task -> Thread.ofPlatform().daemon().start(task));
        assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();

        waiting.invalidate(1);
        answer.countDown();
        under.get(5, TimeUnit.SECONDS);

        assertThat(waiting.build(1).snoozes()).isEmpty();
    }

    @Test
    void anOlderReadFinishingLeavesANewerOnesAnswerToCount() throws Exception {
        List<CountDownLatch> entered = List.of(new CountDownLatch(1), new CountDownLatch(1));
        List<CountDownLatch> answer = List.of(new CountDownLatch(1), new CountDownLatch(1));
        AtomicInteger reads = new AtomicInteger();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            int read = reads.getAndIncrement();
            if (read > 1) {
                throw down();
            }
            entered.get(read).countDown();
            assertThat(answer.get(read).await(5, TimeUnit.SECONDS)).isTrue();
            return read == 0 ? List.of(alarm(8)) : List.of();
        });
        when(schedule.snoozedUntil(8)).thenReturn(Optional.of(EARLY));
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners,
            task -> Thread.ofPlatform().daemon().start(task), Duration.ofSeconds(5));
        CompletableFuture<LiveState> older = onAThread(waiting);
        assertThat(entered.get(0).await(5, TimeUnit.SECONDS)).isTrue();
        waiting.invalidate(1);
        CompletableFuture<LiveState> newer = onAThread(waiting);
        assertThat(entered.get(1).await(5, TimeUnit.SECONDS)).isTrue();

        answer.get(0).countDown();
        older.get(5, TimeUnit.SECONDS);
        answer.get(1).countDown();
        newer.get(5, TimeUnit.SECONDS);

        assertThat(waiting.build(1).snoozes()).isEmpty();
    }

    private static CompletableFuture<LiveState> onAThread(StateAssembler assembler) {
        return CompletableFuture.supplyAsync(() -> assembler.build(1),
            task -> Thread.ofPlatform().daemon().start(task));
    }

    @Test
    void theLastReadOfOnlySoManyUsersIsKept() {
        snoozed(1, 5);
        snoozed(2, 6);
        for (long user = 1; user <= StateAssembler.KEPT + 1; user++) {
            assembler.build(user);
        }

        assertThat(assembler.build(2).snoozes()).containsExactly(new LiveState.Snooze(6, LATE));
        assertThat(assembler.build(1).snoozes()).isEmpty();
    }

    @Test
    void aSnoozeThatHasRungIsNotShownThoughTheScheduleStillHoldsIt() {
        snoozed(1, 5);
        snoozed(2, 6);
        engine.sessions.put(1L, List.of(session(5L, LATE, SessionPhase.STARTING, 4),
            session(null, LATE, SessionPhase.RUNNING, 4)));
        // Another alarm's wake, and this one's from before it was snoozed.
        engine.sessions.put(2L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4),
            session(6L, EARLY, SessionPhase.ENDED, 4)));

        assertThat(assembler.build(1).snoozes()).isEmpty();
        assertThat(assembler.build(2).snoozes()).containsExactly(new LiveState.Snooze(6, LATE));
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
        waiting.build(1);

        waiting.invalidate(1);
        LiveState after = waiting.build(1);
        answer.countDown();

        assertThat(reads).hasValue(2);
        assertThat(after.wakes()).hasSize(1);
    }

    @Test
    void aReadThatDiesOrIsInterruptedStillSendsTheSessions() throws Exception {
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
        when(alarms.findByUserId(1L)).thenThrow(new StackOverflowError());

        assertThat(assembler.build(1).wakes()).hasSize(1);

        CountDownLatch release = new CountDownLatch(1);
        StateAssembler stuck = new StateAssembler(engine, alarms, schedule, settings, banners,
            task -> Thread.ofPlatform().daemon().start(() -> awaited(release)), Duration.ofSeconds(5));
        Thread.currentThread().interrupt();
        LiveState state = stuck.build(1);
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
        engine.unstopped.put(1L, List.of("sonos:atrium"));
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(alarm(9))).thenThrow(down());
        when(settings.get(1)).thenReturn(new SettingsView(false, List.of(), null, null, 35, "linear", false,
            List.of()));
        down.build(1);
        LiveState.Banner setUp = new LiveState.Banner(BannerKind.NOT_SET_UP, null);
        LiveState.Banner alerts = new LiveState.Banner(BannerKind.NO_ALERTS, null);

        LiveState failing = down.build(1);

        assertThat(failing.banners()).containsExactly(
            new LiveState.Banner(BannerKind.STOP_FAILED, "the atrium speaker"), setUp, alerts);
        engine.unstopped.clear();
        assertThat(down.build(1).banners()).containsExactly(setUp, alerts);
    }

    @Test
    void withNoAlarmOnTheSetUpIsNotAskedAfter() {
        when(alarms.findByUserId(1L)).thenReturn(List.of());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of());
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.SONOS_UNREACHABLE, null));
        when(banners.of(1, view, false)).thenReturn(said);

        assertThat(assembler.build(1).banners()).isEqualTo(said);
    }

    @Test
    void anOlderReadFinishingDoesNotKeepANewerOneFromBeingRemembered() throws Exception {
        List<CountDownLatch> entered = List.of(new CountDownLatch(1), new CountDownLatch(1));
        List<CountDownLatch> answer = List.of(new CountDownLatch(1), new CountDownLatch(1));
        AtomicInteger reads = new AtomicInteger();
        when(alarms.findByUserId(1L)).thenAnswer(call -> {
            int read = reads.getAndIncrement();
            if (read > 1) {
                throw down();
            }
            entered.get(read).countDown();
            assertThat(answer.get(read).await(5, TimeUnit.SECONDS)).isTrue();
            return List.of(alarm(read == 0 ? 8 : 5));
        });
        when(schedule.snoozedUntil(8)).thenReturn(Optional.of(EARLY));
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        Executor threads = task -> Thread.ofPlatform().daemon().start(task);
        StateAssembler waiting = new StateAssembler(engine, alarms, schedule, settings, banners, threads,
            Duration.ofSeconds(5));
        CompletableFuture<LiveState> older = CompletableFuture.supplyAsync(() -> waiting.build(1), threads);
        assertThat(entered.get(0).await(5, TimeUnit.SECONDS)).isTrue();
        waiting.invalidate(1);
        CompletableFuture<LiveState> newer = CompletableFuture.supplyAsync(() -> waiting.build(1), threads);
        assertThat(entered.get(1).await(5, TimeUnit.SECONDS)).isTrue();

        answer.get(0).countDown();
        older.get(5, TimeUnit.SECONDS);
        answer.get(1).countDown();
        newer.get(5, TimeUnit.SECONDS);

        assertThat(waiting.build(1).snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
    }
}
