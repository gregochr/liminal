package org.gregochr.liminal.homecontrol;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What liminal sends to and reads from sonos-service about ramps (STEP-9, section 4, "liminal"). One test writes
 * {@code pacts/external/liminal-sonos-service.json}: it makes each request against Pact's mock server, so the file is
 * written by exactly one test and holds the same bytes in every run. Every other test reads one message of that same
 * pact the way liminal's progress display, "struggling" push and end-of-ramp handling will. home-control copies the
 * file into its own {@code pacts/external} folder and its sonos-service verifies it against the running service.
 */
class SonosServicePactTest {

    private static final V4Pact PACT = SonosPacts.built();
    private static final String LOUNGE = "rooms/lounge";

    @Test
    void thePactHasItsRequestsAndItsMessages() {
        Wire.hasExactly(PACT, List.of(SonosPacts.SLEEP, SonosPacts.WAKE, SonosPacts.DELETE, SonosPacts.DELETE_ENDED,
            SonosPacts.DELETE_ENDING, SonosPacts.RAMPING, SonosPacts.STRUGGLING, SonosPacts.NO_RAMP,
            SonosPacts.PAUSED, SonosPacts.OFFLINE, SonosPacts.FAILED, SonosPacts.SUCCEEDED));
    }

    @Test
    void aRunningRampShowsItsProgressAndNoStruggle() {
        RampReads.ramping(Wire.message(PACT, SonosPacts.RAMPING), "sonos", LOUNGE);
    }

    @Test
    void aRampWhoseLastPointFailedIsStruggling() {
        RampReads.struggling(Wire.message(PACT, SonosPacts.STRUGGLING), "sonos", LOUNGE);
    }

    @Test
    void aRoomWithNoRampHasANullRamp() {
        RampReads.noRamp(Wire.message(PACT, SonosPacts.NO_RAMP), "sonos", LOUNGE);
    }

    @Test
    void aPauseCommandCancelsARampAndIsNamed() {
        RampReads.cancelled(Wire.message(PACT, SonosPacts.PAUSED), "sonos", LOUNGE, "paused", true);
    }

    @Test
    void aSpeakerThatStaysOfflineCancelsARampWithNoCommandToName() {
        RampReads.cancelled(Wire.message(PACT, SonosPacts.OFFLINE), "sonos", LOUNGE, "device-offline", false);
    }

    @Test
    void aRampThatFailedAtItsPauseNamesTheProblemAndTheStep() {
        RampReads.failed(Wire.message(PACT, SonosPacts.FAILED), "sonos", LOUNGE, "ramp/pause");
    }

    @Test
    void aRampWhoseEndLandedSucceeded() {
        RampReads.succeeded(Wire.message(PACT, SonosPacts.SUCCEEDED), "sonos", LOUNGE);
    }

    /**
     * The one test that writes the pact file: every request, made against Pact's mock server. It is a class of its
     * own because Pact's extension applies to every test of the class it is registered on, and the message tests need
     * no mock server.
     */
    @Nested
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = SonosPacts.CONSUMER, provider = SonosPacts.PROVIDER)
        V4Pact rampPact(PactBuilder builder) {
            return SonosPacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = SonosPacts.PROVIDER, pactMethod = "rampPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void liminalMakesEveryRampCallItNeeds(MockServer server) throws Exception {
            Wire wire = new Wire(server.getUrl());

            Map<String, Object> sleep = new LinkedHashMap<>();
            sleep.put("rampKey", PactBodies.SLEEP_KEY);
            sleep.put("curve", "logarithmic");
            sleep.put("to", 0);
            sleep.put("durationMs", 1_800_000);
            sleep.put("thenOff", true);
            RampReads.accepted(wire.post(SonosPacts.RAMP_PATH, sleep));

            Map<String, Object> wake = new LinkedHashMap<>();
            wake.put("rampKey", PactBodies.WAKE_KEY);
            wake.put("curve", "wake");
            wake.put("from", 10);
            wake.put("to", 40);
            wake.put("durationMs", 1_200_000);
            RampReads.accepted(wire.post(SonosPacts.RAMP_PATH, wake));

            RampReads.deleted(wire.delete(SonosPacts.RAMP_PATH + "?rampKey=" + PactBodies.WAKE_KEY));
            RampReads.problem(wire.delete(SonosPacts.RAMP_PATH + "?rampKey=" + PactBodies.ENDED_KEY), 404,
                "not-found", "no-ramp");
            RampReads.problem(wire.delete(SonosPacts.RAMP_PATH + "?rampKey=" + PactBodies.PAUSING_KEY), 409,
                "conflict", "ramp-ending");
        }
    }
}
