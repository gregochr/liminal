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
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.STRICT_STUBS)
class HueFadeStepJobTest {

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
    }

    // -- Job data validation --

    @Test
    void execute_skipsWhenBridgeIpMissing() throws Exception {
        run(dataWithout(HueFadeStepJob.KEY_BRIDGE_IP));

        verify(job, never()).createClient(any(), any());
    }

    @Test
    void execute_skipsWhenAppKeyMissing() throws Exception {
        run(dataWithout(HueFadeStepJob.KEY_APP_KEY));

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
        data.put(HueFadeStepJob.KEY_BRIDGE_IP, "192.168.1.50");
        data.put(HueFadeStepJob.KEY_APP_KEY, "app-key");
        data.put(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS, groupedLightIds);
        data.put(HueFadeStepJob.KEY_BRIGHTNESS, brightness);
        data.put(HueFadeStepJob.KEY_COLOR_TEMP_MIREDS, ct);
        data.put(HueFadeStepJob.KEY_TRANSITION_DS, transitionDs);
        return data;
    }

    private JobDataMap dataWithout(String key) {
        JobDataMap data = data("gl-1", 200, 350, 20);
        data.remove(key);
        return data;
    }
}
