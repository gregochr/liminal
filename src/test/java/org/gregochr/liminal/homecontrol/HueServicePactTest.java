package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatObject;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What liminal sends to and reads from hue-service (STEP-9, section 4, and STEP-9G, row L1). One test writes
 * {@code pacts/external/liminal-hue-service.json}: it makes each request against Pact's mock server, so the file is
 * written by exactly one test, with liminal's own client, and holds the same bytes in every run. Every other test reads
 * one message of that same pact, with the follower's own reader or the way the progress display, "struggling" push and
 * end-of-ramp handling will. home-control copies the
 * file into its own {@code pacts/external} folder and its hue-service verifies it against the running service.
 */
@Tag("pact")
class HueServicePactTest {

    private static final V4Pact PACT = HuePacts.built();
    private static final String LOUNGE = "rooms/lounge";

    @Test
    void thePactHasItsRequestsAndItsMessages() {
        Wire.hasExactly(PACT, List.of(HuePacts.DUSK, HuePacts.WAKE, HuePacts.REPOST, HuePacts.DELETE,
            HuePacts.DELETE_ENDED, HuePacts.OFF, HuePacts.CATALOGUE, HuePacts.STATE, HuePacts.LIGHT,
            HuePacts.COMMAND, HuePacts.SNAPSHOT, HuePacts.RAMPING, HuePacts.STRUGGLING, HuePacts.NO_RAMP,
            HuePacts.OVERRIDDEN, HuePacts.EXTERNAL, HuePacts.FAILED, HuePacts.SUCCEEDED));
    }

    @Test
    void theFollowerReadsTheSnapshotOfARoomAZoneAndTheBridge() {
        EventMirror mirror = Wire.follow(PACT, HuePacts.SNAPSHOT, new HomeControlListener() { });

        assertThat(mirror.view().resources()).containsOnlyKeys("bridge/home", LOUNGE, "zones/guest_room");
        assertThat(mirror.view().resources().get(LOUNGE).reported().brightness()).isEqualByComparingTo("40");
    }

    @Test
    void theFollowerReadsARampingState() {
        EventMirror mirror = Wire.follow(PACT, HuePacts.RAMPING, new HomeControlListener() { });

        assertThat(mirror.view().resources().get(LOUNGE).ramp().rampKey()).isEqualTo(PactBodies.DUSK_KEY);
    }

    @Test
    void aRunningRampShowsItsProgressAndNoStruggle() {
        assertThatObject(Wire.message(PACT, HuePacts.RAMPING)).satisfies(RampReads.ramping("hue", LOUNGE));
    }

    @Test
    void aRampWhoseLastPointFailedIsStruggling() {
        assertThatObject(Wire.message(PACT, HuePacts.STRUGGLING)).satisfies(RampReads.struggling("hue", LOUNGE));
    }

    @Test
    void aRoomWithNoRampHasANullRamp() {
        assertThatObject(Wire.message(PACT, HuePacts.NO_RAMP)).satisfies(RampReads.noRamp("hue", LOUNGE));
    }

    @Test
    void aLaterLightingCommandCancelsARampAndIsNamed() {
        assertThatObject(Wire.message(PACT, HuePacts.OVERRIDDEN))
            .satisfies(RampReads.cancelled("hue", LOUNGE, "overridden", true));
    }

    @Test
    void aChangeFromOutsideCancelsARampWithNoCommandToName() {
        assertThatObject(Wire.message(PACT, HuePacts.EXTERNAL))
            .satisfies(RampReads.cancelled("hue", LOUNGE, "external-change", false));
    }

    @Test
    void aRampThatFailedAtItsEndNamesTheProblemAndTheStep() {
        assertThatObject(Wire.message(PACT, HuePacts.FAILED)).satisfies(RampReads.failed("hue", LOUNGE, "ramp/end"));
    }

    @Test
    void aRampWhoseEndLandedSucceeded() {
        assertThatObject(Wire.message(PACT, HuePacts.SUCCEEDED)).satisfies(RampReads.succeeded("hue", LOUNGE));
    }

    /**
     * The one test that writes the pact file: every request, made against Pact's mock server. It is a class of its
     * own because Pact's extension applies to every test of the class it is registered on, and the message tests need
     * no mock server.
     */
    @Nested
    @Tag("pact")
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = HuePacts.CONSUMER, provider = HuePacts.PROVIDER)
        V4Pact huePact(PactBuilder builder) {
            return HuePacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = HuePacts.PROVIDER, pactMethod = "huePact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void liminalMakesEveryCallItNeeds(MockServer server) {
            HomeControlHue hue = new HomeControlHue(URI.create(server.getUrl()));
            HueGroup lounge = HueGroup.parse(LOUNGE);
            CommandResult done = new CommandResult.Done(PactBodies.COMMAND_ID);

            ramps(hue, lounge, done);
            assertThat(hue.off(lounge)).isEqualTo(done);
            assertThat(hue.setLight(lounge, new LightRequest(null, new BigDecimal("40.0"), null, null)))
                .isEqualTo(done);
            reads(hue);
        }

        private void ramps(HomeControlHue hue, HueGroup lounge, CommandResult done) {
            RampRequest dusk = new RampRequest(PactBodies.DUSK_KEY, "cubic", null, BigDecimal.ZERO, 222, 500,
                2_100_000, null, true);
            assertThat(hue.startRamp(lounge, dusk)).isEqualTo(done);
            RampRequest wake = new RampRequest(PactBodies.WAKE_KEY, "wake", BigDecimal.TEN, new BigDecimal(60),
                null, null, 1_800_000, null, false);
            assertThat(hue.startRamp(lounge, wake)).isEqualTo(done);
            RampRequest repost = new RampRequest(PactBodies.DUSK_KEY, "cubic", new BigDecimal("60.0"),
                BigDecimal.ZERO, 222, 500, 2_100_000, Instant.parse("2026-12-14T22:00:00Z"), true);
            assertThat(hue.startRamp(HueGroup.parse("zones/guest_room"), repost)).isEqualTo(done);
            assertThat(hue.deleteRamp(lounge, PactBodies.WAKE_KEY)).isEqualTo(done);
            assertThat(hue.deleteRamp(lounge, PactBodies.ENDED_KEY)).isEqualTo(new CommandResult.Done(null));
        }

        private void reads(HomeControlHue hue) {
            HueCatalogue catalogue = hue.catalogue().orElseThrow();
            assertThat(catalogue.rooms()).singleElement().satisfies(
                room -> assertThat(room.lights()).containsExactly("lounge_lamp"));
            assertThat(catalogue.zones()).hasSize(1);
            RampExpectation dusk = new RampExpectation(LOUNGE, PactBodies.DUSK_KEY, null, BigDecimal.ZERO);
            assertThat(dusk.installedIn(hue.state().orElseThrow(), null)).isTrue();
            assertThat(hue.command(PactBodies.COMMAND_ID)).isInstanceOfSatisfying(CommandLookup.Found.class,
                found -> assertThat(found.outcome().ended()).isTrue());
        }
    }
}
