package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.service.push.NotificationService;
import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What a firing does when something it needs throws, an error as much as an exception. */
class AlarmFiringFailureTest {

    private static final Instant TODAY = Instant.parse("2026-03-02T07:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 3, 2);
    private static final LocalTime TIME = LocalTime.of(7, 0);
    private static final String FAILED = "liminal could not start your alarm.";

    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Engine engine = mock(Engine.class);
    private final Scheduler quartz = mock(Scheduler.class);
    private final StoreBound bound = TestBounds.generous();
    private final FiringLedger ledger = new FiringLedger();
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final AlarmTimes times = AlarmTimesTest.times("UTC");
    private final Error broken = new LinkageError("broken");

    private AlarmFiring firing(OneOffs oneOffs) {
        return new AlarmFiring(alarms, new AlarmSchedule(quartz, times, manager), times, new AlarmLocks(), ledger,
            oneOffs, engine, notifications, Clock.fixed(TODAY, ZoneOffset.UTC),
            bound, userId -> { });
    }

    private AlarmFiring firing() {
        return firing(new OneOffs(alarms, times, ledger, manager, bound));
    }

    private static Alarm oneOff() {
        return Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(AlarmType.ONE_OFF).date(DAY)
            .wakeTime(TIME).build();
    }

    private static AlarmFiring.Due due() {
        return new AlarmFiring.Due(1, 9, TODAY, false, null);
    }

    private void saved() {
        when(engine.fire(1, 4, TODAY)).thenReturn(CompletableFuture.completedFuture(FiringResult.SAVED));
    }

    private void settledAsFailed() {
        verify(notifications, times(1)).alert(9L, "Alarm failed", FAILED);
        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF, DAY, TIME);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void anErrorThrownAsTheWakeIsStartedIsToldOnceAndCleanedUp() {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(engine.fire(1, 4, TODAY)).thenThrow(broken);

        firing().run(due());

        settledAsFailed();
    }

    @Test
    void anErrorCarriedByTheEnginesAnswerIsToldOnceAndCleanedUp() {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(engine.fire(1, 4, TODAY)).thenReturn(CompletableFuture.failedFuture(broken));

        firing().run(due());

        settledAsFailed();
    }

    @Test
    void anAlarmWhoseReadThrowsAnErrorRingsAllTheSame() {
        when(alarms.findById(1L)).thenThrow(broken).thenReturn(Optional.of(oneOff()));
        when(engine.fire(1, 9, TODAY)).thenReturn(CompletableFuture.completedFuture(FiringResult.SAVED));

        firing().run(due());

        verify(engine).fire(1, 9, TODAY);
        verifyNoInteractions(notifications);
    }

    @Test
    void aSnoozeThatCannotBeLookedUpForAnErrorRingsAllTheSame() throws SchedulerException {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(quartz.getJobDetail(Jobs.snoozeJob(1))).thenThrow(broken);
        saved();

        firing().run(new AlarmFiring.Due(1, 9, TODAY, true, TODAY.toString()));

        verify(engine).fire(1, 4, TODAY);
        verifyNoInteractions(notifications);
    }

    @Test
    void aWaitingSnoozeThatCannotBeReadForAnErrorDoesNotKeepTheAlarmFromRinging() throws SchedulerException {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(quartz.getTrigger(Jobs.snoozeTrigger(1))).thenThrow(broken);
        saved();

        firing().run(due());

        verify(engine).fire(1, 4, TODAY);
        verifyNoInteractions(notifications);
    }

    @Test
    void aSnoozeThatIsRingingIsNotCancelledAsAWaitingOne() throws SchedulerException {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(quartz.getTrigger(Jobs.snoozeTrigger(1))).thenReturn(TriggerBuilder.newTrigger()
            .withIdentity(Jobs.snoozeTrigger(1)).startAt(new Date(0)).build());
        when(quartz.getTriggerState(Jobs.snoozeTrigger(1))).thenReturn(Trigger.TriggerState.COMPLETE);
        saved();

        firing().run(due());

        verify(engine).fire(1, 4, TODAY);
        verify(quartz, never()).unscheduleJob(Jobs.snoozeTrigger(1));
    }

    @Test
    void anAlertThatItselfThrowsDoesNotSkipTheCleanUp() {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(engine.fire(1, 4, TODAY)).thenThrow(new IllegalStateException("no"));
        doThrow(broken).when(notifications).alert(9L, "Alarm failed", FAILED);

        firing().run(due());

        settledAsFailed();
    }

    @Test
    void aOneOffThatFailsToBeSwitchedOffStillLeavesTheFiringEnded() {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        saved();
        OneOffs oneOffs = mock(OneOffs.class);
        doThrow(broken).when(oneOffs).retire(1, TODAY);
        AlarmFiring firing = firing(oneOffs);
        AlarmFiring.Due due = due();

        assertThatThrownBy(() -> firing.run(due)).isSameAs(broken);

        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void aOneOffWhoseSwitchingOffThrowsAnErrorIsRememberedForAnotherTry() {
        when(alarms.findById(1L)).thenReturn(Optional.of(oneOff()));
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DAY, TIME)).thenThrow(broken);
        saved();

        firing().run(due());

        assertThat(ledger.owed(1)).contains(TODAY);
        assertThat(ledger.inFlight(1)).isFalse();
    }
}
