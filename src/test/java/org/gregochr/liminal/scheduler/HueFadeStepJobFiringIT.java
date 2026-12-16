package org.gregochr.liminal.scheduler;

import gregochr.hue.client.HueBridgeClient;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.HueBridgeClientFactory;
import org.gregochr.liminal.service.HueFadeStepJob;
import org.junit.jupiter.api.Test;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves a scheduled {@link HueFadeStepJob} is built with its collaborators and reaches the Hue bridge client.
 *
 * <p>The job takes its collaborators through its constructor and Quartz decides when to create it, so no unit test
 * that builds it by hand can notice if the scheduler stops resolving them. This fires one through the real Quartz
 * scheduler and the real Spring context, replacing only the factory that creates the bridge client.
 */
@SpringBootTest
@ActiveProfiles("test")
class HueFadeStepJobFiringIT {

    private static final String BRIDGE_IP = "192.168.1.50";
    private static final String APP_KEY = "it-app-key";

    @Autowired private Scheduler scheduler;
    @Autowired private UserRepository userRepository;
    @Autowired private PlaybackConfigRepository configRepository;
    @MockitoBean private HueBridgeClientFactory clientFactory;

    @Test
    void aScheduledFadeStepResolvesItsCollaboratorsAndCallsTheBridgeClient() throws SchedulerException {
        User user = userRepository.save(User.builder()
                .username("fade-" + System.nanoTime())
                .displayName("Fade Test")
                .passwordHash("x")
                .role(Role.USER)
                .build());
        configRepository.save(PlaybackConfig.builder()
                .user(user)
                .hueBridgeIp(BRIDGE_IP)
                .hueAppKey(APP_KEY)
                .build());
        HueBridgeClient client = mock(HueBridgeClient.class);
        when(clientFactory.create(BRIDGE_IP, APP_KEY)).thenReturn(client);
        when(client.setGroupLightState("gl-1", 200, 350, 20)).thenReturn(true);
        when(client.setGroupLightState("gl-2", 200, 350, 20)).thenReturn(true);

        JobDataMap data = new JobDataMap();
        data.put(HueFadeStepJob.KEY_USER_ID, user.getId());
        data.put(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS, "gl-1,gl-2");
        data.put(HueFadeStepJob.KEY_BRIGHTNESS, 200);
        data.put(HueFadeStepJob.KEY_COLOR_TEMP_MIREDS, 350);
        data.put(HueFadeStepJob.KEY_TRANSITION_DS, 20);
        scheduler.scheduleJob(
                JobBuilder.newJob(HueFadeStepJob.class)
                        .withIdentity("fade-step-" + user.getId(), "fade-it").usingJobData(data).build(),
                TriggerBuilder.newTrigger().withIdentity("fade-trigger-" + user.getId(), "fade-it")
                        .startNow().build());

        // Reaching the client proves the job read the credential through its repository and created the client
        // through its factory; both were handed to it by the context, not set by hand.
        verify(client, timeout(20_000)).setGroupLightState("gl-1", 200, 350, 20);
        verify(client, timeout(20_000)).setGroupLightState("gl-2", 200, 350, 20);
    }
}
