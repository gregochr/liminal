package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.STRICT_STUBS)
class DuskLightFadeSchedulerTest {

    @Mock
    private Scheduler scheduler;

    @Mock
    private DuskLightFadeStepCalculator stepCalculator;

    private DuskLightFadeScheduler service;

    @BeforeEach
    void setUp() {
        service = new DuskLightFadeScheduler(scheduler, stepCalculator);
    }

    // -- startFade: guards --

    @Test
    void startFade_noOpWhenHueDisabled() throws SchedulerException {
        PlaybackConfig config = config();
        config.setHueEnabled(false);

        service.startFade(1L, config, 200, 25);

        verifyNoInteractions(scheduler, stepCalculator);
    }

    @Test
    void startFade_noOpWhenNoRoomsSelected() throws SchedulerException {
        PlaybackConfig config = config();
        config.setHueRoomIds(List.of());

        service.startFade(1L, config, 200, 25);

        verifyNoInteractions(scheduler, stepCalculator);
    }

    @Test
    void startFade_noOpWhenRoomsNull() throws SchedulerException {
        PlaybackConfig config = config();
        config.setHueRoomIds(null);

        service.startFade(1L, config, 200, 25);

        verifyNoInteractions(scheduler, stepCalculator);
    }

    @Test
    void startFade_noOpWhenBridgeIpNull() throws SchedulerException {
        PlaybackConfig config = config();
        config.setHueBridgeIp(null);

        service.startFade(1L, config, 200, 25);

        verifyNoInteractions(scheduler, stepCalculator);
    }

    @Test
    void startFade_noOpWhenAppKeyNull() throws SchedulerException {
        PlaybackConfig config = config();
        config.setHueAppKey(null);

        service.startFade(1L, config, 200, 25);

        verifyNoInteractions(scheduler, stepCalculator);
    }

    @Test
    void startFade_schedulesNothingWhenNoStepsCalculated() throws SchedulerException {
        when(stepCalculator.calculateSteps(anyInt(), anyLong(), any(), any())).thenReturn(List.of());

        service.startFade(1L, config(), 0, 25);

        verify(scheduler, never()).scheduleJob(any(), any());
    }

    // -- startFade: scheduling --

    @Test
    void startFade_schedulesOneJobPerStep() throws SchedulerException {
        stubSteps(step(200, 300, 1_000), step(100, 400, 2_000), step(0, 500, 3_000));

        service.startFade(1L, config(), 200, 25);

        verify(scheduler, times(3)).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void startFade_fadeRunsLongerThanTheMusicRamp() throws SchedulerException {
        // Lights keep dimming past the point the music stops
        stubSteps(step(200, 300, 1_000));
        ArgumentCaptor<Long> duration = ArgumentCaptor.forClass(Long.class);

        service.startFade(1L, config(), 200, 25);

        verify(stepCalculator).calculateSteps(eq(200), duration.capture(),
                eq(DuskLightFadeCalculator.Curve.ADVANCED), any(Instant.class));
        long expectedMs = (25L + DuskLightFadeScheduler.EXTRA_FADE_MINUTES) * 60_000;
        assertThat(duration.getValue()).isEqualTo(expectedMs);
    }

    @Test
    void startFade_groupsJobsByUserSoTheyCanBeCancelledAsOne() throws SchedulerException {
        stubSteps(step(200, 300, 1_000));
        ArgumentCaptor<JobDetail> job = ArgumentCaptor.forClass(JobDetail.class);

        service.startFade(42L, config(), 200, 25);

        verify(scheduler).scheduleJob(job.capture(), any(Trigger.class));
        assertThat(job.getValue().getKey().getGroup()).isEqualTo("hue-42");
    }

    @Test
    void startFade_putsUserIdAndRoomsInJobDataButNeverTheCredential() throws SchedulerException {
        stubSteps(step(200, 300, 1_000));
        ArgumentCaptor<JobDetail> job = ArgumentCaptor.forClass(JobDetail.class);

        service.startFade(1L, config(), 200, 25);

        verify(scheduler).scheduleJob(job.capture(), any(Trigger.class));
        var data = job.getValue().getJobDataMap();
        assertThat(data.getLong(HueFadeStepJob.KEY_USER_ID)).isEqualTo(1L);
        assertThat(data.getString(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS)).isEqualTo("gl-1,gl-2");
        assertThat(data.getIntValue(HueFadeStepJob.KEY_BRIGHTNESS)).isEqualTo(200);
        assertThat(data.getIntValue(HueFadeStepJob.KEY_COLOR_TEMP_MIREDS)).isEqualTo(300);

        // The point of this test. Quartz serialises the JobDataMap into
        // QRTZ_JOB_DETAILS.JOB_DATA under a JDBC job store, so anything here is written to
        // the database in plaintext. The bridge IP and app key must be resolved at execution
        // time instead — assert on the values, not the key names, so a renamed key cannot
        // sneak the credential back in.
        assertThat(data.getWrappedMap().values()).doesNotContain("app-key", "192.168.1.50");
    }

    @Test
    void startFade_convertsTransitionMillisToDeciseconds() throws SchedulerException {
        stubSteps(step(200, 300, 2_500));
        ArgumentCaptor<JobDetail> job = ArgumentCaptor.forClass(JobDetail.class);

        service.startFade(1L, config(), 200, 25);

        verify(scheduler).scheduleJob(job.capture(), any(Trigger.class));
        assertThat(job.getValue().getJobDataMap().getIntValue(HueFadeStepJob.KEY_TRANSITION_DS)).isEqualTo(25);
    }

    @Test
    void startFade_clampsSubDecisecondTransitionsToOne() throws SchedulerException {
        // Hue rejects a zero transition — a 40ms gap must still send 1ds
        stubSteps(step(200, 300, 40));
        ArgumentCaptor<JobDetail> job = ArgumentCaptor.forClass(JobDetail.class);

        service.startFade(1L, config(), 200, 25);

        verify(scheduler).scheduleJob(job.capture(), any(Trigger.class));
        assertThat(job.getValue().getJobDataMap().getIntValue(HueFadeStepJob.KEY_TRANSITION_DS)).isEqualTo(1);
    }

    @Test
    void startFade_schedulesRemainingStepsAfterOneFails() throws SchedulerException {
        // A single rejected step must not cost the user the rest of the fade
        stubSteps(step(200, 300, 1_000), step(100, 400, 1_000), step(0, 500, 1_000));
        when(scheduler.scheduleJob(any(JobDetail.class), any(Trigger.class)))
                .thenThrow(new SchedulerException("boom"))
                .thenReturn(new Date());

        service.startFade(1L, config(), 200, 25);

        verify(scheduler, times(3)).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    // -- cancelFade --

    @Test
    void cancelFade_deletesEveryPendingStepForTheUser() throws SchedulerException {
        Set<JobKey> keys = Set.of(new JobKey("hue-step-42-0", "hue-42"), new JobKey("hue-step-42-1", "hue-42"));
        when(scheduler.getJobKeys(any())).thenReturn(keys);

        service.cancelFade(42L);

        ArgumentCaptor<List<JobKey>> deleted = ArgumentCaptor.forClass(List.class);
        verify(scheduler).deleteJobs(deleted.capture());
        assertThat(deleted.getValue()).containsExactlyInAnyOrderElementsOf(keys);
    }

    @Test
    void cancelFade_doesNothingWhenNoStepsPending() throws SchedulerException {
        when(scheduler.getJobKeys(any())).thenReturn(Set.of());

        service.cancelFade(42L);

        verify(scheduler, never()).deleteJobs(any());
    }

    @Test
    void cancelFade_swallowsSchedulerFailure() throws SchedulerException {
        when(scheduler.getJobKeys(any())).thenThrow(new SchedulerException("boom"));

        assertThatNoException().isThrownBy(() -> service.cancelFade(42L));
    }

    // -- Helpers --

    private void stubSteps(FadeStep... steps) {
        when(stepCalculator.calculateSteps(anyInt(), anyLong(), any(), any())).thenReturn(List.of(steps));
    }

    private FadeStep step(int brightness, int ct, long transitionMs) {
        return new FadeStep(brightness, ct, Instant.now().plusMillis(1_000), transitionMs);
    }

    private PlaybackConfig config() {
        return PlaybackConfig.builder()
                .hueEnabled(true)
                .hueBridgeIp("192.168.1.50")
                .hueAppKey("app-key")
                .hueRoomIds(List.of("gl-1", "gl-2"))
                .build();
    }
}
