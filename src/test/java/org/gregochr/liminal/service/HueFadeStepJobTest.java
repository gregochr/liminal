package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.gregochr.liminal.model.PlaybackConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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
    private CircuitBreakerRegistry hueBreakers;
    private HueChaosConfig chaosConfig;
    private HueFadeStepJob job;
    private final List<String> clientRequests = new ArrayList<>();

    @BeforeEach
    void setUp() {
        registry = CircuitBreakerRegistry.ofDefaults();
        chaosConfig = new HueChaosConfig();

        job = newJob(registry, chaosConfig);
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

        assertThat(clientRequests).isEmpty();
    }

    @Test
    void execute_skipsWhenAppKeyMissing() throws Exception {
        when(configRepository.findByUserId(1L))
                .thenReturn(Optional.of(hueConfig("192.168.1.50", null)));

        run(data("gl-1", 200, 350, 20));

        assertThat(clientRequests).isEmpty();
    }

    @Test
    void execute_skipsWhenNoConfigExistsForTheUser() throws Exception {
        when(configRepository.findByUserId(1L)).thenReturn(Optional.empty());

        run(data("gl-1", 200, 350, 20));

        assertThat(clientRequests).isEmpty();
    }

    @Test
    void execute_skipsWhenGroupedLightIdsMissing() throws Exception {
        run(dataWithout(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS));

        assertThat(clientRequests).isEmpty();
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
        job = newJob(null, chaosConfig);

        run(data("gl-1", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
    }

    @Test
    void execute_worksWithoutChaosConfig() throws Exception {
        job = newJob(registry, null);

        run(data("gl-1", 200, 350, 20));

        verify(client).setGroupLightState("gl-1", 200, 350, 20);
    }

    // -- Circuit breaker accounting: hue-java-client reports failure as false, not as an exception --

    @Test
    void execute_aRefusedCommandIsRecordedByTheBreakerAsAFailure() throws Exception {
        when(client.setGroupLightState("gl-1", 200, 350, 20)).thenReturn(false);

        run(data("gl-1", 200, 350, 20));

        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfSuccessfulCalls()).isZero();
    }

    @Test
    void execute_anAcceptedCommandIsRecordedByTheBreakerAsASuccess() throws Exception {
        when(client.setGroupLightState("gl-1", 200, 350, 20)).thenReturn(true);

        run(data("gl-1", 200, 350, 20));

        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(1);
        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void execute_aRefusedTurnOffIsRecordedByTheBreakerAsAFailure() throws Exception {
        // The final step of a fade takes the other client method; it needs the same accounting.
        when(client.turnGroupLightOff("gl-1", 30)).thenReturn(false);

        run(data("gl-1", 0, 500, 30));

        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    void execute_aRefusedBrightnessOnlyCommandIsRecordedByTheBreakerAsAFailure() throws Exception {
        chaosConfig.setCTRejected(true);
        when(client.setBrightness("gl-1", 50)).thenReturn(false);

        run(data("gl-1", 127, 350, 20));

        assertThat(registry.circuitBreaker("hue").getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    }

    @Test
    void execute_aRefusedCommandStillDoesNotThrowOutOfTheJob() throws Exception {
        // The contract the breaker accounting must not break: a missed Hue step never
        // interrupts the sleep flow. The exception is thrown inside the breaker and stopped here.
        when(client.setGroupLightState(anyString(), anyInt(), anyInt(), anyInt())).thenReturn(false);

        assertThatNoException().isThrownBy(() -> run(data("gl-1,gl-2", 200, 350, 20)));

        // and the second light is still attempted
        verify(client).setGroupLightState("gl-2", 200, 350, 20);
    }

    @Test
    void execute_tenRefusedStepsOpenTheBreakerAndTheEleventhNeverReachesTheBridge() throws Exception {
        newHueRegistry();
        when(client.setGroupLightState("gl-1", 200, 350, 20)).thenReturn(false);

        for (int i = 1; i <= 9; i++) {
            run(data("gl-1", 200, 350, 20));
        }
        assertThat(breakerState()).as("nine failures are below the ten-call window").isEqualTo(State.CLOSED);

        run(data("gl-1", 200, 350, 20));
        assertThat(breakerState()).as("the tenth failure fills the window at 100%% failure, over the 60%% threshold")
                .isEqualTo(State.OPEN);

        run(data("gl-1", 200, 350, 20));
        verify(client, times(10)).setGroupLightState("gl-1", 200, 350, 20);
    }

    @Test
    void execute_sixFailuresInTenOpenTheBreakerButFiveDoNot() throws Exception {
        // The hue breaker's threshold is 60%: 5 of 10 stays closed, 6 of 10 opens.
        newHueRegistry();
        when(client.setGroupLightState("gl-1", 200, 350, 20))
                .thenReturn(false, true, false, true, false, true, false, true, false, true);
        for (int i = 0; i < 10; i++) {
            run(data("gl-1", 200, 350, 20));
        }
        assertThat(breakerState()).as("5 failures in 10 calls is 50%%, under 60%%")
                .isEqualTo(State.CLOSED);

        newHueRegistry();
        when(client.setGroupLightState("gl-2", 200, 350, 20))
                .thenReturn(false, true, false, true, false, true, false, true, false, false);
        for (int i = 0; i < 10; i++) {
            run(data("gl-2", 200, 350, 20));
        }
        assertThat(breakerState()).as("6 failures in 10 calls is 60%%, which meets the threshold")
                .isEqualTo(State.OPEN);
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

    /**
     * A registry whose "hue" breaker has the production shape from application.yml: a 10-call
     * window opening at 60% failures. (The default registry would need 100 calls to open.)
     * {@code HueCircuitBreakerIT} checks these numbers against the real file.
     */
    private CircuitBreakerRegistry newHueRegistry() {
        hueBreakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(10)
                .failureRateThreshold(60)
                .build());
        job = newJob(hueBreakers, chaosConfig);
        return hueBreakers;
    }

    private State breakerState() {
        return hueBreakers.circuitBreaker("hue").getState();
    }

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

    /** A job built the way Spring builds one, whose bridge client is the mock and whose requests are recorded. */
    private HueFadeStepJob newJob(CircuitBreakerRegistry breakers, HueChaosConfig chaos) {
        return new HueFadeStepJob(breakers, configRepository, new HueBridgeClientFactory(), chaos) {
            @Override
            HueBridgeClient createClient(String bridgeIp, String appKey) {
                clientRequests.add(bridgeIp + "/" + appKey);
                return client;
            }
        };
    }

    private static PlaybackConfig hueConfig(String bridgeIp, String appKey) {
        return PlaybackConfig.builder().hueBridgeIp(bridgeIp).hueAppKey(appKey).build();
    }
}
