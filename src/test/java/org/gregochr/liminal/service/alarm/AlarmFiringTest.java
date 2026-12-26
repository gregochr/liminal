package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.junit.jupiter.api.Test;
import org.quartz.SchedulerException;
import org.springframework.dao.DataAccessResourceFailureException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Which firings ring, and what follows one. */
class AlarmFiringTest extends AlarmFiringFixture {

    @Test
    void anAlarmIsInFlightUntilEveryFiringOfItHasEnded() {
        ledger.began(4, 3);
        ledger.began(4, 3);

        ledger.ended(4, 3);
        assertThat(ledger.inFlight(3)).isTrue();
        ledger.ended(4, 3);
        assertThat(ledger.inFlight(3)).isFalse();
    }

    @Test
    void aStopSavedWithTheAlarmKeepsWhatHadFallenDueFromRingingButNothingLater() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        alarm.setStoppedAt(TODAY);

        firing.run(due(TODAY, false));
        firing.run(snoozeDue());
        assertThat(engine.firings).isEmpty();

        alarm.setStoppedAt(TODAY.minusSeconds(1));
        firing.run(due(TODAY, false));
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anEarlierStopDoesNotSilenceALaterFiring() {
        stored(AlarmType.RECURRING, true);
        ledger.callOff(9, 1, TODAY.minusSeconds(1));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aOneOffThatCouldNotBeSwitchedOffIsRememberedAndAFiringIsNoLongerInFlight() {
        stored(AlarmType.ONE_OFF, true);
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new DataAccessResourceFailureException("x"));

        firing.run(due(TODAY, false));

        assertThat(ledger.owed(1)).contains(TODAY);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void ringsWithTheTimeItWasDueAndTheAlarmsOwner() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).singleElement().satisfies(fired -> {
            assertThat(fired.userId()).isEqualTo(4);
            assertThat(fired.due()).isEqualTo(TODAY);
        });
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void aMissedFiringWhoseNextIsAlsoPastDoesNothing() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY.minusSeconds(86_400), false));

        assertThat(engine.firings).isEmpty();
    }

    @Test
    void aFiringWhoseNextIsStillToComeRingsHoweverLateAndOneDueNowSupersedesIt() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        alarm.setWakeTime(LocalTime.of(12, 1));
        firing.run(due(Instant.parse("2026-03-01T12:01:00Z"), false));
        assertThat(engine.firings).hasSize(1);

        alarm.setWakeTime(LocalTime.of(12, 0));
        firing.run(due(Instant.parse("2026-03-01T12:00:00Z"), false));
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aDisabledAlarmDoesNotRingExceptFromASnooze() {
        stored(AlarmType.RECURRING, false);

        firing.run(due(TODAY, false));
        assertThat(engine.firings).isEmpty();
        firing.run(snoozeDue());
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aDeletedAlarmDoesNotRing() {
        when(alarms.findById(1L)).thenReturn(Optional.empty());

        firing.run(due(TODAY, false));
        firing.run(snoozeDue());

        assertThat(engine.firings).isEmpty();
        verifyNoInteractions(notifications);
    }

    @Test
    void anAlarmThatCannotBeReadRingsForTheUserKeptInTheJob() {
        when(alarms.findById(1L)).thenThrow(new DataAccessResourceFailureException("down"));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).singleElement().satisfies(fired -> assertThat(fired.userId()).isEqualTo(9));
        verifyNoInteractions(notifications);
    }

    @Test
    void aFiringCancelsAWaitingSnooze() {
        stored(AlarmType.RECURRING, true);
        schedule.snooze(1, 4, NOW.plusSeconds(60), NOW.minusSeconds(480));

        firing.run(due(TODAY, false));

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void aScheduleThatCannotBeReadStillRingsAlarmAndSnooze() throws SchedulerException {
        stored(AlarmType.RECURRING, true);
        quartz.shutdown();

        firing.run(due(TODAY, false));
        firing.run(due(TODAY, true));

        assertThat(engine.firings).hasSize(2);
    }

    @Test
    void anEngineThatFailsIsSaidOnThePhone() {
        stored(AlarmType.RECURRING, true);
        engine.failure = new IllegalStateException("broken");

        firing.run(due(TODAY, false));

        verify(notifications).alert(9L, "Alarm failed", "liminal could not start your alarm.");
    }

    @Test
    void theScreensAreToldOnceAFiringIsSettled() {
        firing.run(new AlarmFiring.Due(1, 9, NOW, false, null));

        assertThat(told).containsExactly(9L);
    }

    @Test
    void aOneOffIsSwitchedOffOnceItsFiringIsSettled() {
        stored(AlarmType.ONE_OFF, true);

        firing.run(due(TODAY, false));

        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void aOneOffMovedToLaterWhileRingingStaysOn() {
        Alarm alarm = stored(AlarmType.ONE_OFF, true);
        alarm.setDate(LocalDate.of(2026, 3, 3));

        firing.run(due(TODAY, false));

        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void aFiringThatCarriesNoNoteOfTheTimeItWasBuiltForStillRings() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anAlarmChangedInAllButItsTimeStillRings() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        AlarmFiring.Due due = scheduled(alarm);
        alarm.setTargetVolume(12);

        firing.run(due);

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anotherUsersStopDoesNotKeepAnAlarmFromRinging() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        ledger.callOff(5, 1, NOW);

        firing.run(scheduled(alarm));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aOneOffThatCannotBeSwitchedOffDoesNotFailTheJob() {
        stored(AlarmType.ONE_OFF, true);
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new DataAccessResourceFailureException("x"));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aFiringThatShouldNotRingIsNotToldAsAFailure() {
        stored(AlarmType.RECURRING, false);
        firing.run(due(TODAY, false));
        ledger.callOff(9, 1, NOW);
        firing.run(due(TODAY, false));

        assertThat(engine.firings).isEmpty();
        verifyNoInteractions(notifications);
    }

    @Test
    void aSnoozeThatRingsLeavesItsOneOffAsItIs() {
        stored(AlarmType.ONE_OFF, true);

        firing.run(snoozeDue());

        assertThat(engine.firings).hasSize(1);
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }
}
