package org.gregochr.liminal.service;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.alarm.ScheduleCheck;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.live.Followers;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.TaskScheduler;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class StartupTest {

    private final Engine engine = mock(Engine.class);
    private final Followers followers = mock(Followers.class);
    private final ScheduleCheck check = mock(ScheduleCheck.class);
    private final Scheduler quartz = mock(Scheduler.class);
    private final TaskScheduler later = mock(TaskScheduler.class);
    private final MutableClock clock = new MutableClock();
    private final HomeControlSonos sonos = mock(HomeControlSonos.class);
    private final HomeControlHue hue = mock(HomeControlHue.class);
    private final List<String> exits = new ArrayList<>();
    private final Startup startup = new Startup(engine, followers, check, quartz, later, clock, sonos, hue,
        Runnable::run, () -> exits.add("exit"));

    private void answering() {
        when(sonos.state()).thenReturn(Optional.empty());
        when(hue.state()).thenReturn(Optional.empty());
    }

    @Test
    void startsInOrderWithQuartzLast() throws SchedulerException {
        answering();

        startup.start();

        InOrder order = inOrder(engine, followers, check, quartz);
        order.verify(engine).resume();
        order.verify(followers).start();
        order.verify(check).run();
        order.verify(quartz).start();
        verify(sonos).state();
        verify(hue).state();
        ArgumentCaptor<Runnable> next = ArgumentCaptor.forClass(Runnable.class);
        verify(later).schedule(next.capture(), org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(120)));
        assertThat(exits).isEmpty();
    }

    @Test
    void aServiceThatAnswersIsAskedOnce() {
        when(sonos.state()).thenReturn(Optional.of(mock(org.gregochr.liminal.homecontrol.ServiceState.class)));
        when(hue.state()).thenReturn(Optional.of(mock(org.gregochr.liminal.homecontrol.ServiceState.class)));

        startup.start();

        verify(sonos).state();
        verify(hue).state();
    }

    @Test
    void stopsQuartzFirstThenTheEngineThenTheFollowers() throws SchedulerException {
        startup.stop();

        InOrder order = inOrder(quartz, engine, followers);
        order.verify(quartz).standby();
        order.verify(engine).shutdown();
        order.verify(followers).close();
    }

    @Test
    void aStepThatFailsDoesNotKeepTheLaterOnesFromRunning() throws SchedulerException {
        answering();
        doThrow(new IllegalStateException()).when(engine).resume();
        doThrow(new IllegalStateException()).when(followers).start();
        doThrow(new SchedulerException("x")).when(quartz).standby();
        doThrow(new IllegalStateException()).when(engine).shutdown();

        startup.start();
        startup.stop();

        verify(check).run();
        verify(quartz).start();
        verify(followers).close();
    }

    @Test
    void aCheckThatFailsIsTriedAgainFifteenSecondsLaterUntilItWorks() {
        answering();
        doThrow(new IllegalStateException()).doNothing().when(check).run();
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);

        startup.start();
        verify(later).schedule(retry.capture(), org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(15)));
        retry.getValue().run();

        verify(check, times(2)).run();
    }

    @Test
    void aCheckIsNotRetriedOnceTheAppIsClosing() {
        answering();
        doThrow(new IllegalStateException()).when(check).run();
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        startup.start();
        verify(later).schedule(retry.capture(), org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(15)));

        startup.stop();
        retry.getValue().run();

        verify(check, times(1)).run();
    }

    @Test
    void theSchedulesGoOnBeingCheckedEveryTwoMinutes() {
        answering();
        ArgumentCaptor<Runnable> next = ArgumentCaptor.forClass(Runnable.class);
        startup.start();
        verify(later).schedule(next.capture(), org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(120)));

        next.getValue().run();

        verify(check, times(2)).run();
        verify(later, times(2)).schedule(next.capture(),
            org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(120)));
    }

    @Test
    void theAppExitsWhenQuartzCannotStart() throws SchedulerException {
        answering();
        doThrow(new SchedulerException("no database")).when(quartz).start();

        startup.start();

        assertThat(exits).containsExactly("exit");
    }

    @Test
    void aCheckThatGoesOnFailingIsLoggedOnce(CapturedOutput output) {
        answering();
        doThrow(new IllegalStateException()).when(check).run();
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        startup.start();
        verify(later).schedule(retry.capture(), org.mockito.ArgumentMatchers.eq(clock.instant().plusSeconds(15)));

        retry.getValue().run();

        assertThat(output.getAll().split("alarm schedules could not be checked; it is tried again", -1)).hasSize(2);
    }
}
