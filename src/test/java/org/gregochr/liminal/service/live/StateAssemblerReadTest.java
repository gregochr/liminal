package org.gregochr.liminal.service.live;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Executor;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** The reads behind the live state when the database is down, hangs, or answers late. */
class StateAssemblerReadTest extends StateAssemblerFixture {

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
    void theMarkFollowsTheStoredAlarmsNotTheSessionsAndIsKeptWhileTheyCannotBeRead() {
        Alarm on = Alarm.builder().id(5L).enabled(true).build();
        Alarm off = Alarm.builder().id(5L).enabled(false).build();
        when(alarms.findByUserId(1L)).thenThrow(down()).thenReturn(List.of(on), List.of(on), List.of(off))
            .thenThrow(down());

        String neverRead = assembler.build(1).alarms();
        String first = assembler.build(1).alarms();
        engine.sessions.put(1L, List.of(session(5L, LATE, SessionPhase.RUNNING, 4)));
        String ringing = assembler.build(1).alarms();
        String switchedOff = assembler.build(1).alarms();
        String databaseDown = assembler.build(1).alarms();

        assertThat(neverRead).isNull();
        assertThat(first).isNotNull().isEqualTo(ringing).isNotEqualTo(switchedOff);
        assertThat(databaseDown).isEqualTo(switchedOff);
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
