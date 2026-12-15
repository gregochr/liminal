package org.gregochr.liminal.scheduler;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.AlarmJob;
import org.gregochr.liminal.service.PlaybackSource;
import org.gregochr.liminal.service.SonosPlaybackService;
import org.junit.jupiter.api.Test;
import org.quartz.JobBuilder;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/**
 * Proves a scheduled {@link AlarmJob} still gets every collaborator it needs and fires.
 *
 * <p>The job takes its collaborators through its constructor, and Quartz, not Spring, decides
 * when to create it. Every unit test builds the job by hand, so none of them can notice if the
 * scheduler stops resolving those constructor arguments, and an alarm job that cannot be
 * built is an alarm that silently never rings. This test fires one through the real Quartz
 * scheduler and the real Spring context, with only the Sonos device boundary replaced.
 */
@SpringBootTest
@ActiveProfiles("test")
class AlarmJobFiringIT {

    private static final String STREAM_URL = "http://media-ice.musicradio.com/ClassicFMMP3";
    private static final String DEVICE_ID = "speaker-1";

    @Autowired private Scheduler scheduler;
    @Autowired private AlarmRepository alarmRepository;
    @Autowired private PlaybackConfigRepository configRepository;
    @Autowired private UserRepository userRepository;
    @MockitoBean private SonosPlaybackService sonosPlaybackService;

    @Test
    void aScheduledAlarmJobIsBuiltWithItsCollaboratorsAndPlaysTheAlarm() throws SchedulerException {
        User user = userRepository.save(User.builder()
                .username("firing-" + System.nanoTime())
                .displayName("Firing Test")
                .passwordHash("x")
                .role(Role.USER)
                .build());
        PlaybackConfig config = configRepository.save(PlaybackConfig.builder()
                .user(user)
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of(DEVICE_ID))
                .build());
        Alarm alarm = alarmRepository.save(Alarm.builder()
                .user(user)
                .alarmType(AlarmType.ONE_OFF)
                .wakeTime(LocalTime.of(7, 0))
                .startVolume(20)
                .targetVolume(20)
                .rampDurationMinutes(1)
                .enabled(true)
                .build());

        scheduler.scheduleJob(
                JobBuilder.newJob(AlarmJob.class).withIdentity("firing-" + alarm.getId(), "firing-it")
                        .usingJobData(AlarmJob.ALARM_ID_KEY, alarm.getId()).build(),
                TriggerBuilder.newTrigger().withIdentity("firing-trigger-" + alarm.getId(), "firing-it")
                        .startNow().build());

        // Reaching the Sonos boundary proves the job was built with its collaborators: it read
        // the alarm and the playback config through two repositories and then called the
        // playback service it was given.
        verify(sonosPlaybackService, timeout(20_000))
                .startPlayback(eq(new PlaybackSource.Stream(STREAM_URL)), eq(List.of(DEVICE_ID)), sameConfigAs(config));
        verify(sonosPlaybackService, timeout(20_000)).setVolume(eq(List.of(DEVICE_ID)), eq(20), sameConfigAs(config));
        // The one-off alarm is disabled in the job's finally block, after the wake completes.
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(alarmRepository.findById(alarm.getId()).orElseThrow().getEnabled())
                        .as("a one-off alarm is disabled once it has fired")
                        .isFalse());
    }

    /** The job loads its own copy of the config, and the entity has no value equality: match on id. */
    private static PlaybackConfig sameConfigAs(PlaybackConfig expected) {
        return argThat(actual -> actual != null && expected.getId().equals(actual.getId()));
    }
}
