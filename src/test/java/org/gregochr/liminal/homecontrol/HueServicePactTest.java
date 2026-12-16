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
 * What liminal sends to and reads from hue-service about ramps (STEP-9, section 4, "liminal"). One test writes
 * {@code pacts/external/liminal-hue-service.json}: it makes each request against Pact's mock server, so the file is
 * written by exactly one test and holds the same bytes in every run. Every other test reads one message of that same
 * pact the way liminal's progress display, "struggling" push and end-of-ramp handling will. home-control copies the
 * file into its own {@code pacts/external} folder and its hue-service verifies it against the running service.
 */
class HueServicePactTest {

    private static final V4Pact PACT = HuePacts.built();
    private static final String LOUNGE = "rooms/lounge";

    @Test
    void thePactHasItsRequestsAndItsMessages() {
        Wire.hasExactly(PACT, List.of(HuePacts.DUSK, HuePacts.WAKE, HuePacts.REPOST, HuePacts.DELETE,
            HuePacts.DELETE_ENDED, HuePacts.OFF, HuePacts.RAMPING, HuePacts.STRUGGLING, HuePacts.NO_RAMP,
            HuePacts.OVERRIDDEN,
            HuePacts.EXTERNAL, HuePacts.FAILED, HuePacts.SUCCEEDED));
    }

    @Test
    void aRunningRampShowsItsProgressAndNoStruggle() {
        RampReads.ramping(Wire.message(PACT, HuePacts.RAMPING), "hue", LOUNGE);
    }

    @Test
    void aRampWhoseLastPointFailedIsStruggling() {
        RampReads.struggling(Wire.message(PACT, HuePacts.STRUGGLING), "hue", LOUNGE);
    }

    @Test
    void aRoomWithNoRampHasANullRamp() {
        RampReads.noRamp(Wire.message(PACT, HuePacts.NO_RAMP), "hue", LOUNGE);
    }

    @Test
    void aLaterLightingCommandCancelsARampAndIsNamed() {
        RampReads.cancelled(Wire.message(PACT, HuePacts.OVERRIDDEN), "hue", LOUNGE, "overridden", true);
    }

    @Test
    void aChangeFromOutsideCancelsARampWithNoCommandToName() {
        RampReads.cancelled(Wire.message(PACT, HuePacts.EXTERNAL), "hue", LOUNGE, "external-change", false);
    }

    @Test
    void aRampThatFailedAtItsEndNamesTheProblemAndTheStep() {
        RampReads.failed(Wire.message(PACT, HuePacts.FAILED), "hue", LOUNGE, "ramp/end");
    }

    @Test
    void aRampWhoseEndLandedSucceeded() {
        RampReads.succeeded(Wire.message(PACT, HuePacts.SUCCEEDED), "hue", LOUNGE);
    }

    /**
     * The one test that writes the pact file: every request, made against Pact's mock server. It is a class of its
     * own because Pact's extension applies to every test of the class it is registered on, and the message tests need
     * no mock server.
     */
    @Nested
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = HuePacts.CONSUMER, provider = HuePacts.PROVIDER)
        V4Pact rampPact(PactBuilder builder) {
            return HuePacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = HuePacts.PROVIDER, pactMethod = "rampPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void liminalMakesEveryRampCallItNeeds(MockServer server) throws Exception {
            Wire wire = new Wire(server.getUrl());

            Map<String, Object> dusk = new LinkedHashMap<>();
            dusk.put("rampKey", PactBodies.DUSK_KEY);
            dusk.put("curve", "cubic");
            dusk.put("to", 0);
            dusk.put("mirekFrom", 222);
            dusk.put("mirekTo", 500);
            dusk.put("durationMs", 2_100_000);
            dusk.put("thenOff", true);
            RampReads.accepted(wire.post(HuePacts.RAMP_PATH, dusk));

            Map<String, Object> wake = new LinkedHashMap<>();
            wake.put("rampKey", PactBodies.WAKE_KEY);
            wake.put("curve", "wake");
            wake.put("from", 10);
            wake.put("to", 60);
            wake.put("durationMs", 1_800_000);
            RampReads.accepted(wire.post(HuePacts.RAMP_PATH, wake));

            Map<String, Object> repost = new LinkedHashMap<>(dusk);
            repost.put("from", 60.0);
            repost.put("startAt", "2026-12-14T22:00:00.000Z");
            RampReads.accepted(wire.post(HuePacts.ZONE_RAMP_PATH, repost));

            RampReads.deleted(wire.delete(HuePacts.RAMP_PATH + "?rampKey=" + PactBodies.WAKE_KEY));
            RampReads.problem(wire.delete(HuePacts.RAMP_PATH + "?rampKey=" + PactBodies.ENDED_KEY), 404, "not-found",
                "no-ramp");

            RampReads.ended(wire.postNoBody(HuePacts.OFF_PATH), "off");
        }
    }
}
