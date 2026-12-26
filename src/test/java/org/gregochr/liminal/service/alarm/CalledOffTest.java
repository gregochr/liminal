package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** What a person has stopped or un-snoozed does not ring, whatever the database is doing. */
class CalledOffTest extends CalledOffFixture {

    @Test
    void aSnoozeStoppedWhileTheDatabaseIsDownDoesNotRingAndIsCancelledLater() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        when(alarms.markStopped(1L, 4L, NOW)).thenThrow(new DataAccessResourceFailureException("down"));

        service.stop(4, 1).join();

        assertThat(schedule.snoozedUntil(1)).contains(SNOOZE_AT);
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        check.run();
        assertThat(schedule.snoozedUntil(1)).isEmpty();
        assertThat(ledger.cancelsOwed()).isEmpty();
        // The screens showed it as still to come.
        assertThat(told).containsExactly(4L);
    }

    @Test
    void aStopThatFindsTheAlarmBusyStillKeepsItsSnoozeFromRinging() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        locks.lock(1).lock();
        try {
            CompletableFuture.runAsync(() -> service.stop(4, 1).join(), TestBounds.THREADS).join();
        } finally {
            locks.lock(1).unlock();
        }

        assertThat(schedule.snoozedUntil(1)).contains(SNOOZE_AT);
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        check.run();
        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void afterARestartTheSavedStopReachesTheSnoozeSetBeforeItAndNoLaterOne() {
        Alarm alarm = stored();
        alarm.setStoppedAt(NOW);
        // Standing in the schedule, and nothing in memory: only the saved stop can hold it back.
        schedule.snooze(1, 4, SNOOZE_AT, SET);

        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(1)))).isTrue();
    }

    @Test
    void aSnoozeSetAfterAStopRingsAndSoDoesTomorrowsFiring() {
        stored();
        ledger.callOff(4, 1, NOW);
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));

        check.run();
        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(1)))).isTrue();
        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void aSnoozeThatDoesNotSayWhenItWasSetCountsAsSetASnoozesLengthBeforeItRings() {
        assertThat(snoozeDue(SNOOZE_AT, SET)).isEqualTo(new AlarmFiring.Due(1, 4, SNOOZE_AT, true,
            SNOOZE_AT.toString()));
    }

    @Test
    void aSnoozeCancelledWhileTheDatabaseIsDownDoesNotRingButTheAlarmStill() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        when(alarms.findByIdAndUserId(1L, 4L)).thenThrow(new DataAccessResourceFailureException("down"));

        assertThatThrownBy(() -> service.cancelSnooze(4, 1)).isInstanceOf(DataAccessException.class);

        assertThat(ledger.cancelsOwed()).containsOnlyKeys(new FiringLedger.Owner(4, 1));
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        assertThat(rings(alarmDue(FELL_DUE))).isTrue();
    }

    @Test
    void aCancelThatIsDoneIsNoLongerOwed() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);

        service.cancelSnooze(4, 1);
        assertThat(ledger.cancelsOwed()).isEmpty();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        service.stop(4, 1).join();

        assertThat(schedule.snoozedUntil(1)).isEmpty();
        assertThat(ledger.cancelsOwed()).isEmpty();
    }

    @Test
    void aStopThatLandsLateLeavesAloneWhatWasAskedForSince() throws InterruptedException {
        stored();
        ringing();
        CountDownLatch reached = new CountDownLatch(1);
        when(alarms.markStopped(1L, 4L, NOW)).thenAnswer(call -> {
            reached.countDown();
            hung.await();
            return 1;
        });
        service.stop(4, 1).join();
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
        // Since the press: the alarm has rung again, and been snoozed.
        clock.advance(Duration.ofSeconds(100));
        assertThat(rings(alarmDue(NOW.plusSeconds(100)))).isTrue();
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(100));
        engine.calls.clear();

        hung.countDown();
        for (Thread late : threads) {
            late.join(Duration.ofSeconds(5));
        }

        assertThat(engine.calls).isEmpty();
        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(100)))).isTrue();
    }

    @Test
    void aSnoozePressedOnceTheWakeIsThereSurvivesTheFiringThatMadeIt() {
        stored();
        // In the schedule by the time the firing looks, and set after the engine was handed the firing.
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));

        assertThat(rings(alarmDue(FELL_DUE))).isTrue();

        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
    }

    @Test
    void aSnoozeStillWaitingAsTheAlarmFiresIsReplacedByIt() {
        stored();
        schedule.snooze(1, 4, TOMORROW, NOW.minusSeconds(1));

        assertThat(rings(alarmDue(FELL_DUE))).isTrue();

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }
}
