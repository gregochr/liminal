package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.service.FieldsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** A change to an alarm calls off what had fallen due, and stops what rings, whatever the database does. */
class CalledOffChangeTest extends CalledOffFixture {

    private void unreadable() {
        when(alarms.findById(1L)).thenThrow(new DataAccessResourceFailureException("down"));
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void whatHadFallenDueBeforeAChangeDoesNotRingThoughTheAlarmCannotThenBeRead(Change how) {
        stored();

        change(how);
        unreadable();

        assertThat(rings(alarmDue(FELL_DUE))).isFalse();
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        assertThat(ledger.cancelsOwed()).isEmpty();
        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void anAlarmSwitchedOnAgainRingsTheNextTime() {
        stored();
        service.setEnabled(4, 1, false);
        clock.advance(Duration.ofSeconds(1));
        service.setEnabled(4, 1, true);

        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void anEditThatIsRefusedStopsNothing() {
        stored();
        ringing();
        Alarm wrong = stored();
        wrong.setEnabled(false);
        wrong.setDays(List.of());

        assertThatThrownBy(() -> service.update(4, 1, wrong)).isInstanceOf(FieldsException.class);

        assertThat(engine.calls).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void aRingingWakeIsStoppedByAChangeThatCannotHaveTheAlarm(Change how) {
        stored();
        ringing();
        locks.lock(1).lock();
        try {
            CompletableFuture<Void> asked = CompletableFuture.runAsync(() -> change(how), TestBounds.THREADS);
            assertThatThrownBy(() -> asked.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(DataAccessException.class);
        } finally {
            locks.lock(1).unlock();
        }

        assertThat(engine.calls).containsExactly("stopWake 1");
    }

    @Test
    void anotherUsersChangeStopsNothingBeforeItIsRefused() {
        ringing();

        assertThatThrownBy(() -> service.setEnabled(5, 1, false)).isInstanceOf(AlarmNotFoundException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void aCheckWhoseReadHangsLetsGoOfTheAlarm() throws Exception {
        schedule.set(stored());
        when(alarms.findById(1L)).thenAnswer(call -> {
            hung.await();
            return Optional.empty();
        });

        CompletableFuture<Void> run = CompletableFuture.runAsync(check::run, TestBounds.THREADS);

        assertThatThrownBy(() -> run.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(locks.lock(1).isLocked()).isFalse();
    }
}
