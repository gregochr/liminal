package org.gregochr.liminal.service.alarm;

import org.quartz.JobKey;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.quartz.SchedulerException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Snoozing and stopping an alarm. */
class AlarmServiceStopTest extends AlarmServiceFixture {

    @Test
    void aRingingWakeIsSnoozedForNineMinutesAndThenStopped() {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));

        PendingSnooze snooze = service.snooze(sam, id);

        assertThat(snooze).isEqualTo(new PendingSnooze(id, NOW.plusSeconds(540)));
        assertThat(schedule.snoozedUntil(id)).contains(NOW.plusSeconds(540));
        assertThat(engine.calls).containsExactly("stopWake " + id);
        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ConflictException.class)
            .hasMessageContaining("already snoozed");

        service.cancelSnooze(sam, id);
        assertThat(schedule.snoozedUntil(id)).isEmpty();
    }

    @Test
    void onlyAWakeThatIsLiveCanBeSnoozed() {
        long id = service.create(sam, weekly()).getId();
        for (List<org.gregochr.liminal.service.engine.EngineSession> sessions : List.of(
                List.<org.gregochr.liminal.service.engine.EngineSession>of(),
                List.of(FakeEngine.wake(id, SessionPhase.ENDED)),
                List.of(FakeEngine.wake(id, SessionPhase.STOPPING)),
                List.of(FakeEngine.wake(id + 1, SessionPhase.RUNNING)),
                List.of(FakeEngine.sleep(SessionPhase.RUNNING)))) {
            engine.sessions.put(sam, sessions);

            assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ConflictException.class);
        }
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.STARTING)));
        assertThat(service.snooze(sam, id).alarmId()).isEqualTo(id);
    }

    @Test
    void aSnoozeThatCannotBeStoredLeavesTheMusicPlaying() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));
        quartz.shutdown();

        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ScheduleException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void stopCancelsTheSnoozeAndStopsTheWake() {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));

        // Calling the snooze off is something stopped, though the engine found it quiet.
        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.STOPPING);

        assertThat(schedule.snoozedUntil(id)).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake " + id);
        assertThat(ledger.calledOff(sam, id, false, NOW)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"false, QUIET, QUIET", "false, NO_SESSION, NO_SESSION", "true, NO_SESSION, STOPPING",
        "true, OTHER_MUSIC, OTHER_MUSIC"})
    void aPendingSnoozeCountsAsStoppingUnlessTheEngineHasMoreToSay(boolean snoozed, StopOutcome engineSaid,
            StopOutcome said) {
        long id = service.create(sam, weekly()).getId();
        if (snoozed) {
            schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));
        }
        engine.outcome = CompletableFuture.completedFuture(engineSaid);

        assertThat(service.stop(sam, id).join()).isEqualTo(said);
    }

    @ParameterizedTest
    @CsvSource({"STOPPING, QUIET, STOPPING", "STOPPING, NO_SESSION, STOPPING",
        "STOPPING, COULD_NOT_STOP, COULD_NOT_STOP",
        "QUIET, OTHER_MUSIC, OTHER_MUSIC", "NO_SESSION, QUIET, QUIET"})
    void theTwoStopsOfARingingAlarmAreAnsweredAsOne(StopOutcome first, StopOutcome second, StopOutcome said) {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));
        engine.outcomes.add(CompletableFuture.completedFuture(first));
        engine.outcomes.add(CompletableFuture.completedFuture(second));

        assertThat(service.stop(sam, id).join()).isEqualTo(said);
    }

    @Test
    void theWakeIsStoppedEvenIfTheSnoozeCannotBeCancelled() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        quartz.shutdown();

        assertThatThrownBy(() -> service.stop(sam, id)).isInstanceOf(ScheduleException.class);
        assertThat(engine.calls).hasSize(1);
        assertThatThrownBy(() -> service.delete(sam, id)).isInstanceOf(ScheduleException.class);
        assertThatThrownBy(() -> service.setEnabled(sam, id, false)).isInstanceOf(ScheduleException.class);

        assertThat(engine.calls).hasSize(3).containsOnly("stopWake " + id);
        assertThat(alarms.findById(id).orElseThrow().getEnabled()).isTrue();
    }

    @Test
    void whileStillStartingUpNothingCanBeSnoozedButStopIsPassedOn() {
        long id = service.create(sam, weekly()).getId();
        engine.loaded = false;

        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(UnavailableException.class);
        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.QUIET);
        assertThat(engine.calls).contains("stopWake " + id);
    }

    @Test
    void whenAnAlarmWasStoppedIsSavedWithItForARestartToSee() {
        long id = service.create(sam, weekly()).getId();

        service.stop(sam, id).join();

        assertThat(alarms.findById(id).orElseThrow().getStoppedAt()).isEqualTo(NOW);
    }

    @Test
    void aSnoozeSetSinceThePressDoesNotCountAsStopping() {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.plusSeconds(1));

        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.QUIET);
    }

    @Test
    void theJobOfASnoozeThatIsRingingIsNotOneWaiting() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW, NOW.minusSeconds(540));
        // As Quartz leaves it while the job runs: the trigger has gone and the job is still there.
        JobKey job = Jobs.snoozeJob(id);
        quartz.addJob(quartz.getJobDetail(job).getJobBuilder().storeDurably().build(), true, true);
        quartz.unscheduleJob(Jobs.snoozeTrigger(id));
        assertThat(quartz.checkExists(job)).isTrue();

        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.QUIET);
    }
}
