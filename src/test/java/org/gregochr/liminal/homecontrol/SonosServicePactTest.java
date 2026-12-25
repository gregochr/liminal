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
 * What liminal sends to and reads from sonos-service (STEP-9, section 4, and STEP-9G, row L1). One test writes
 * {@code pacts/external/liminal-sonos-service.json}: it makes each request against Pact's mock server, so the file is
 * written by exactly one test, with liminal's own client, and holds the same bytes in every run. Every other test reads
 * one message of that same pact, with the follower's own reader or the way the progress display, "struggling" push and
 * end-of-ramp handling will. home-control copies the
 * file into its own {@code pacts/external} folder and its sonos-service verifies it against the running service.
 */
@Tag("pact")
class SonosServicePactTest {

    private static final V4Pact PACT = SonosPacts.built();
    private static final String LOUNGE = "rooms/lounge";

    @Test
    void thePactHasItsRequestsAndItsMessages() {
        Wire.hasExactly(PACT, List.of(SonosPacts.SLEEP, SonosPacts.WAKE, SonosPacts.REPOST, SonosPacts.PAUSE,
            SonosPacts.CATALOGUE, SonosPacts.STATE, SonosPacts.STATE_GROUP, SonosPacts.PLAY_ALONE,
            SonosPacts.PLAY_GROUP, SonosPacts.PLAY_UNKNOWN, SonosPacts.PLAY_UNPLAYABLE, SonosPacts.PLAY_OFFLINE,
            SonosPacts.UNMUTE, SonosPacts.VOLUME, SonosPacts.COMMAND, SonosPacts.LISTING, SonosPacts.SNAPSHOT,
            SonosPacts.RAMPING,
            SonosPacts.STRUGGLING, SonosPacts.NO_RAMP, SonosPacts.PAUSED, SonosPacts.OFFLINE, SonosPacts.FAILED,
            SonosPacts.SUCCEEDED));
    }

    @Test
    void theFollowerReadsTheSnapshotAsAPlayingGroup() {
        EventMirror mirror = Wire.follow(PACT, SonosPacts.SNAPSHOT, new HomeControlListener() { });

        ResourceState lounge = mirror.view().resources().get(LOUNGE);
        assertThat(lounge.reported().playback()).isEqualTo("PLAYING");
        assertThat(lounge.reported().members()).containsExactly("bed1", "lounge");
        assertThat(lounge.reported().volume()).isEqualTo(20);
        assertThat(mirror.view().resources()).containsKey("household/home");
    }

    @Test
    void theFollowerReadsARampingStateAndItsEnd() {
        EventMirror ramping = Wire.follow(PACT, SonosPacts.RAMPING, new HomeControlListener() { });
        assertThat(ramping.view().resources().get(LOUNGE).ramp().rampKey()).isEqualTo(PactBodies.SLEEP_KEY);

        List<CommandOutcome> heard = new java.util.ArrayList<>();
        Wire.follow(PACT, SonosPacts.PAUSED, new HomeControlListener() {
            @Override
            public void onCommand(String resource, CommandOutcome outcome) {
                heard.add(outcome);
            }
        });
        assertThat(heard).singleElement().satisfies(outcome -> {
            assertThat(outcome.status()).isEqualTo("cancelled");
            assertThat(outcome.cancelReason()).isEqualTo("paused");
            assertThat(outcome.ended()).isTrue();
        });
    }

    @Test
    void aRunningRampShowsItsProgressAndNoStruggle() {
        assertThatObject(Wire.message(PACT, SonosPacts.RAMPING)).satisfies(RampReads.ramping("sonos", LOUNGE));
    }

    @Test
    void aRampWhoseLastPointFailedIsStruggling() {
        assertThatObject(Wire.message(PACT, SonosPacts.STRUGGLING)).satisfies(RampReads.struggling("sonos", LOUNGE));
    }

    @Test
    void aRoomWithNoRampHasANullRamp() {
        assertThatObject(Wire.message(PACT, SonosPacts.NO_RAMP)).satisfies(RampReads.noRamp("sonos", LOUNGE));
    }

    @Test
    void aPauseCommandCancelsARampAndIsNamed() {
        assertThatObject(Wire.message(PACT, SonosPacts.PAUSED))
            .satisfies(RampReads.cancelled("sonos", LOUNGE, "paused", true));
    }

    @Test
    void aSpeakerThatStaysOfflineCancelsARampWithNoCommandToName() {
        assertThatObject(Wire.message(PACT, SonosPacts.OFFLINE))
            .satisfies(RampReads.cancelled("sonos", LOUNGE, "device-offline", false));
    }

    @Test
    void aRampThatFailedAtItsPauseNamesTheProblemAndTheStep() {
        assertThatObject(Wire.message(PACT, SonosPacts.FAILED))
            .satisfies(RampReads.failed("sonos", LOUNGE, "ramp/pause"));
    }

    @Test
    void aRampWhoseEndLandedSucceeded() {
        assertThatObject(Wire.message(PACT, SonosPacts.SUCCEEDED)).satisfies(RampReads.succeeded("sonos", LOUNGE));
    }

    /**
     * The only tests that write the pact file: every request, made against Pact's mock server. It is a class of its
     * own because Pact's extension applies to every test of the class it is registered on, and the message tests need
     * no mock server.
     */
    @Nested
    @Tag("pact")
    @ExtendWith(PactConsumerTestExt.class)
    class WritesThePact {

        @Pact(consumer = SonosPacts.CONSUMER, provider = SonosPacts.PROVIDER)
        V4Pact sonosPact(PactBuilder builder) {
            return SonosPacts.pact(builder);
        }

        @Test
        @PactTestFor(providerName = SonosPacts.PROVIDER, pactMethod = "sonosPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void liminalMakesEveryCallItNeeds(MockServer server) {
            HomeControlSonos sonos = new HomeControlSonos(URI.create(server.getUrl()));
            CommandResult done = new CommandResult.Done(PactBodies.COMMAND_ID);

            ramps(sonos, done);
            assertThat(sonos.pause("lounge")).isEqualTo(done);
            reads(sonos);
            plays(sonos, done);
            assertThat(sonos.unmute("lounge")).isEqualTo(done);
            assertThat(sonos.setVolume("lounge", 10)).isEqualTo(done);
        }

        private void ramps(HomeControlSonos sonos, CommandResult done) {
            RampRequest sleep = new RampRequest(PactBodies.SLEEP_KEY, "logarithmic", null, BigDecimal.ZERO, null,
                null, 1_800_000, null, true);
            assertThat(sonos.startRamp("lounge", sleep)).isEqualTo(done);
            RampRequest wake = new RampRequest(PactBodies.WAKE_KEY, "wake", BigDecimal.TEN, new BigDecimal(40), null,
                null, 1_200_000, null, false);
            assertThat(sonos.startRamp("lounge", wake)).isEqualTo(done);
            RampRequest repost = new RampRequest(PactBodies.SLEEP_KEY, "logarithmic", new BigDecimal(40),
                BigDecimal.ZERO, null, null, 1_800_000, Instant.parse("2026-12-14T22:00:00Z"), true);
            assertThat(sonos.startRamp("bed1", repost)).isEqualTo(done);
        }

        private void reads(HomeControlSonos sonos) {
            SonosCatalogue catalogue = sonos.catalogue().orElseThrow();
            assertThat(catalogue.rooms()).extracting(SonosCatalogue.Room::key).containsExactly("lounge");
            assertThat(catalogue.favourites()).singleElement().satisfies(favourite -> {
                assertThat(favourite.type()).isEqualTo("radio");
                assertThat(favourite.playable()).isTrue();
            });
            ServiceState fresh = sonos.state().orElseThrow();
            assertThat(fresh.resource(LOUNGE).orElseThrow().reported().playback()).isEqualTo("PLAYING");
            RampExpectation sleep = new RampExpectation(LOUNGE, PactBodies.SLEEP_KEY, null, BigDecimal.ZERO);
            assertThat(sleep.installedIn(fresh, null)).isTrue();
            assertThat(fresh.resource(LOUNGE).orElseThrow().pendingCommandId()).isNull();
            assertThat(sonos.command(PactBodies.COMMAND_ID)).isInstanceOfSatisfying(CommandLookup.Found.class,
                found -> assertThat(found.outcome().ended()).isTrue());
            assertThat(sonos.commands("lounge").orElseThrow()).singleElement().satisfies(listed -> {
                assertThat(listed.command()).isEqualTo("pause");
                assertThat(listed.clientId()).isEqualTo("deck");
                assertThat(listed.at()).isNotNull();
            });
        }

        @Pact(consumer = SonosPacts.CONSUMER, provider = SonosPacts.PROVIDER)
        V4Pact groupPact(PactBuilder builder) {
            return SonosPacts.groupPact(builder);
        }

        @Test
        @PactTestFor(providerName = SonosPacts.PROVIDER, pactMethod = "groupPact", pactVersion = PactSpecVersion.V4)
        @MockServerConfig(hostInterface = "127.0.0.1", port = "0")
        void liminalReadsWhatAWakeDecidesOn(MockServer server) {
            ServiceState state = new HomeControlSonos(URI.create(server.getUrl())).state().orElseThrow();

            for (String path : List.of(LOUNGE, "rooms/bed1")) {
                ResourceState room = state.resource(path).orElseThrow();
                assertThat(room.pendingCommandId()).isNull();
                assertThat(room.reported().playback()).isEqualTo("PLAYING");
                assertThat(room.reported().members()).containsExactly("bed1", "lounge");
                assertThat(room.reported().favourite()).isEqualTo("radio_one");
                assertThat(room.reported().muted()).isFalse();
            }
        }

        private void plays(HomeControlSonos sonos, CommandResult done) {
            assertThat(sonos.playFavourite("lounge", "radio_one", List.of(), null)).isEqualTo(done);
            assertThat(sonos.playFavourite("bed1", "radio_one", List.of("lounge"), 10)).isEqualTo(done);
            assertThat(sonos.playFavourite("lounge", "missing_one", List.of(), null))
                .isEqualTo(new CommandResult.Refused("unknown-resource", null));
            assertThat(sonos.playFavourite("lounge", "signed_out_one", List.of(), null))
                .isEqualTo(new CommandResult.Refused("unplayable", null));
            assertThat(sonos.playFavourite("bed1", "radio_one", List.of(), null))
                .isEqualTo(new CommandResult.NotApplied("device-offline"));
        }
    }
}
