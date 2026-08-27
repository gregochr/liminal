package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.gregochr.liminal.model.PlaybackConfig;
import java.util.Optional;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.STRICT_STUBS)
class HueFadeStepJobTest {

    @Mock
    private org.gregochr.liminal.repository.PlaybackConfigRepository configRepository;

    @Mock
    private JobExecutionContext context;

    @Mock
    private HueBridgeClient client;

    private CircuitBreakerRegistry registry;
    private HueChaosConfig chaosConfig;
    private HueFadeStepJob job;

    @BeforeEach
    void setUp() {
        registry = CircuitBreakerRegistry.ofDefaults();
        chaosConfig = new HueChaosConfig();

        job = spy(new HueFadeStepJob());
        // lenient: the three "missing job data" tests below return before createClient is
        // ever reached, so the stub is unused there; every other test in this class hits it.
        lenient().doReturn(client).when(job).createClient(any(), any());
        job.setCircuitBreakerRegistry(registry);
        job.setHueChaosConfig(chaosConfig);
        job.setConfigRepository(configRepository);
        job.setHueClientFactory(null);   // createClient is stubbed directly in these tests
        // The credential is resolved per execution now; most tests want it to resolve.
        lenient().when(configRepository.findByUserId(1L))
                .thenReturn(Optional.of(hueConfig("192.168.1.50", "app-key")));
    }

    // -- Job data validation --

    @Test
    void execute_skipsWhenBridgeIpMissing() throws Exception {
        // The credential now comes from PlaybackConfig, not job data, so "missing" means
        // the stored config has no bridge IP.
        when(configRepository.findByUserId(1L))
                .thenReturn(Optional.of(hueConfig(null, "app-key")));

        run(data("gl-1", 200, 350, 20));

        verify(job, never()).createClient(any(), any());
    }

    @Test
    void execute_skipsWhenAppKeyMissing() throws Exception {
        when(configRepository.findByUserId(1L))
                .thenReturn(Optional.of(hueConfig("192.168.1.50", null)));

        run(data("gl-1", 200, 350, 20));

        verify(job, never()).createClient(any(), any());
    }

    @Test
    void execute_skipsWhenNoConfigExistsForTheUser() throws Exception {
        when(configRepository.findByUserId(1L)).thenReturn(Optional.empty());

        run(data("gl-1", 200, 350, 20));

        verify(job, never()).createClient(any(), any());
    }

    @Test
    void execute_skipsWhenGroupedLightIdsMissing() throws Exception {
        run(dataWithout(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS));

        verify(job, never()).createClient(any(), any());
    }

    // -- Grouped light ID parsing --

    @Test
    void execute_appliesStepToEveryGroupedLight() throws Exception {
        run(data("gl-1,gl-2,gl-3", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
        verify(client).setGroupLightState("gl-2", 200, 350, 20);
        verify(client).setGroupLightState("gl-3", 200, 350, 20);
    }

    @Test
    void execute_trimsWhitespaceAroundIds() throws Exception {
        run(data(" gl-1 , gl-2 ", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
        verify(client).setGroupLightState("gl-2", 200, 350, 20);
    }

    @Test
    void execute_ignoresEmptyIdSegments() throws Exception {
        run(data("gl-1,,gl-2,", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
        verify(client).setGroupLightState("gl-2", 200, 350, 20);
        verify(client, times(2)).setGroupLightState(anyString(), anyInt(), anyInt(), anyInt());
    }

    // -- Brightness handling --

    @Test
    void execute_zeroBrightnessTurnsLightsOff() throws Exception {
        run(data("gl-1", 0, 500, 30));

        verify(client).turnGroupLightOff("gl-1", 30);
        verify(client, never()).setGroupLightState(anyString(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void execute_nonZeroBrightnessSetsGroupState() throws Exception {
        run(data("gl-1", 128, 400, 15));

        verify(client).setGroupLightState("gl-1", 128, 400, 15);
        verify(client, never()).turnGroupLightOff(anyString(), anyInt());
    }

    // -- Resilience --

    @Test
    void execute_continuesToNextLightAfterOneFails() throws Exception {
        // An unreachable lamp must not strand the rest of the room at full brightness
        when(client.setGroupLightState(eq("gl-1"), anyInt(), anyInt(), anyInt()))
                .thenThrow(new RuntimeException("bridge unreachable"));

        run(data("gl-1,gl-2", 200, 350, 20));

        verify(client).setGroupLightState("gl-2", 200, 350, 20);
    }

    @Test
    void execute_swallowsBridgeFailure() throws Exception {
        when(client.setGroupLightState(anyString(), anyInt(), anyInt(), anyInt()))
                .thenThrow(new RuntimeException("bridge unreachable"));

        assertThatNoException().isThrownBy(() -> run(data("gl-1", 200, 350, 20)));
    }

    @Test
    void execute_skipsBridgeCallsWhileCircuitBreakerIsOpen() throws Exception {
        registry.circuitBreaker("hue").transitionToOpenState();

        run(data("gl-1,gl-2", 200, 350, 20));

        verifyNoInteractions(client);
    }

    @Test
    void execute_survivesOpenCircuitBreakerWithoutThrowing() throws Exception {
        registry.circuitBreaker("hue").transitionToOpenState();

        assertThatNoException().isThrownBy(() -> run(data("gl-1", 200, 350, 20)));
    }

    @Test
    void execute_worksWithoutACircuitBreakerRegistry() throws Exception {
        // Quartz can instantiate the job before Spring injection completes
        job.setCircuitBreakerRegistry(null);

        run(data("gl-1", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
    }

    @Test
    void execute_worksWithoutChaosConfig() throws Exception {
        job.setHueChaosConfig(null);

        run(data("gl-1", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
    }

    // -- Chaos hooks --

    @Test
    void execute_chaosFailNextSkipsTheBridgeEntirely() throws Exception {
        chaosConfig.setFailNextSteps(5);

        run(data("gl-1,gl-2", 200, 350, 20));

        verifyNoInteractions(client);
    }

    @Test
    void execute_chaosCtRejectedFallsBackToBrightnessOnly() throws Exception {
        // Some bulbs reject colour temperature — brightness alone must still land
        chaosConfig.setCTRejected(true);

        run(data("gl-1", 127, 350, 20));

        verify(client).setBrightness("gl-1", 50); // 127/254 → 50%
        verify(client, never()).setGroupLightState(anyString(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void execute_chaosCtRejectedStillTurnsLightsOffAtZeroBrightness() throws Exception {
        chaosConfig.setCTRejected(true);

        run(data("gl-1", 0, 500, 30));

        verify(client).turnGroupLightOff("gl-1", 30);
        verify(client, never()).setBrightness(anyString(), anyInt());
    }

    // -- Helpers --

    private void run(JobDataMap data) throws Exception {
        when(context.getMergedJobDataMap()).thenReturn(data);
        job.executeInternal(context);
    }

    private JobDataMap data(String groupedLightIds, int brightness, int ct, int transitionDs) {
        JobDataMap data = new JobDataMap();
        data.put(HueFadeStepJob.KEY_USER_ID, 1L);
        data.put(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS, groupedLightIds);
        data.put(HueFadeStepJob.KEY_BRIGHTNESS, brightness);
        data.put(HueFadeStepJob.KEY_COLOR_TEMP_MIREDS, ct);
        data.put(HueFadeStepJob.KEY_TRANSITION_DS, transitionDs);
        return data;
    }

    /** groupedLightIds is still carried in job data, unlike the credential. */
    private JobDataMap dataWithout(String key) {
        JobDataMap data = data("gl-1", 200, 350, 20);
        data.remove(key);
        return data;
    }

    private static PlaybackConfig hueConfig(String bridgeIp, String appKey) {
        return PlaybackConfig.builder().hueBridgeIp(bridgeIp).hueAppKey(appKey).build();
    }
}
