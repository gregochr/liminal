package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/** When a ramp counts as installed. */
class SettlerRampTest extends SettlerFixture {

    @Test
    void aRampIsInstalledAsSoonAsAFreshStateShowsItThoughItsCommandStillRuns() {
        reads.lookups.add(found("running"));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
        assertThat(reads.stateReads).isEqualTo(seconds(0, 1, 2));
        assertThat(reads.commandReads).hasSize(2);
    }

    @Test
    void aRampWhoseResponseWasLostIsInstalledWithoutWaitingThirtySeconds() {
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(null, EXPECTED)).isEqualTo(new Settlement.Installed(null));
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void aRampRebasedByAVolumeNudgeIsStillKnownByItsCommandId() {
        reads.states.add(Optional.of(state(ramp(ID, "sleep-1", BigDecimal.ZERO, STARTS.plusSeconds(90)))));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
    }

    @Test
    void aRampWithoutAStartIsKnownByItsKeyAndTarget() {
        reads.states.add(Optional.of(state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, null))));
        RampExpectation noStart = new RampExpectation(ROOM, "sleep-1", null, BigDecimal.ZERO);

        assertThat(settle(null, noStart)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void aStartIsComparedToTheMillisecondAsTheServiceWritesIt() {
        reads.states.add(Optional.of(INSTALLED));
        RampExpectation fine = new RampExpectation(ROOM, "sleep-1", STARTS.plusNanos(999_999), BigDecimal.ZERO);

        assertThat(settle(null, fine)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void somebodyElsesRampIsNotThisOne() {
        List<ServiceState> others = List.of(
            state(ramp(OTHER, "sleep-2", BigDecimal.ZERO, STARTS)),
            state(ramp(OTHER, "sleep-1", BigDecimal.ONE, STARTS)),
            state(ramp(OTHER, "sleep-1", null, STARTS)),
            state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, STARTS.plusSeconds(1))),
            state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, null)),
            new ServiceState(Map.of("rooms/bed1", INSTALLED.resource(ROOM).orElseThrow())),
            IDLE);
        for (ServiceState other : others) {
            assertThat(EXPECTED.installedIn(other, null)).as(other.toString()).isFalse();
            assertThat(EXPECTED.installedIn(other, ID)).as(other.toString()).isFalse();
        }
        assertThat(EXPECTED.installedIn(INSTALLED, null)).isTrue();
    }

    @Test
    void theExpectationIsMadeFromThePost() {
        RampRequest ramp = new RampRequest("sleep-1", "linear", null, BigDecimal.ZERO, null, null, 1000, STARTS,
            false);

        assertThat(RampExpectation.of(ROOM, ramp)).isEqualTo(EXPECTED);
    }

    @Test
    void aRampThatNeverAppearsIsSettledByItsEndedCommand() {
        reads.lookups.add(found("running"));
        reads.lookups.add(found("failed"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Ended(outcome("failed"), IDLE));
    }

    @Test
    void aRampThatNeverAppearsWithoutAnIdIsSettledAfterThirtySeconds() {
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(null, EXPECTED)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aRampThatAppearsOnlyInTheStateReadAfterItsCommandEndedIsInstalled() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
        assertThat(reads.stateReads).hasSize(2);
    }

    @Test
    void anEndedRampCommandIsStillLookedForInTheState() {
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settler.settle(new CommandResult.Unknown("device-timeout", null, true), ROOM, EXPECTED,
            MutableClock.START.plusSeconds(600), stop)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void aLostRampResponseIsSettledAgainstARealService() throws IOException {
        try (FakeService service = new FakeService()) {
            service.hangUp("POST", "/v1/rooms/lounge/ramp");
            service.answer("GET", "/v1/state", 200, "{\"resources\":{\"rooms/lounge\":{\"ramp\":{"
                + "\"rampKey\":\"sleep-1\",\"to\":0,\"startAt\":\"2026-12-14T22:00:05.000Z\"}}}}");
            HomeControlSonos sonos = new HomeControlSonos(service.url());
            RampRequest post = new RampRequest("sleep-1", "linear", null, BigDecimal.ZERO, null, null, 1000, STARTS,
                false);
            CommandResult lost = sonos.startRamp("lounge", post);
            assertThat(lost).isInstanceOf(CommandResult.Unknown.class);

            Settlement settled = new Settler(sonos, clock, Pause.realTime())
                .settle((CommandResult.Unknown) lost, ROOM, RampExpectation.of(ROOM, post),
                    MutableClock.START.plusSeconds(600), stop);

            assertThat(settled).isEqualTo(new Settlement.Installed(null));
        }
    }
}
