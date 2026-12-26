package org.gregochr.liminal.session;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service that writes a {@code ramp} member liminal cannot read in full: whichever field it is, the session goes on
 * through its ticks and a restart, posts each fade once, and ends as it would have.
 */
class UnreadableRampTest extends EngineFixture {

    private static final List<String> FIELDS = List.of("commandId", "rampKey", "curve", "from", "to", "mirekFrom",
        "mirekTo", "durationMs", "startAt", "endAt", "thenOff", "state", "failures", "lastProblem");

    /** Said once as it starts, and once more as a restart takes it up. */
    private static final String STARTED_SLEEP = "started SLEEP";

    private static final String STARTED_WAKE = "started WAKE";

    private record Spoilt(String name, Consumer<ObjectNode> ramp) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Spoilt> spoilt() {
        return Stream.concat(Stream.of(new Spoilt("nothing", ramp -> { })),
            Stream.concat(FIELDS.stream().flatMap(field -> Stream.of(
                new Spoilt(field + " missing", ramp -> ramp.remove(field)),
                new Spoilt(field + " of the wrong type", ramp -> ramp.putArray(field)))),
            // What a start and a length together say when the end is not said.
            Stream.of(new Spoilt("endAt and startAt missing", ramp -> ramp.remove(List.of("endAt", "startAt"))))));
    }

    private void restart() {
        engine.shutdown();
        sim.run(Duration.ofSeconds(5));
        engine = engine();
        engine.resume();
    }

    private void spoil(Spoilt spoilt) {
        sonos.spoil = spoilt.ramp();
        hue.spoil = spoilt.ramp();
    }

    private List<String> posts(FakeApi api) {
        return api.done.stream().filter(entry -> entry.startsWith("ramp ")).toList();
    }

    @ParameterizedTest
    @MethodSource("spoilt")
    void aSleepGoesOnAndEndsWithEachFadePostedOnce(Spoilt spoilt) {
        spoil(spoilt);
        startSleep(sleep());
        minutes(5);
        restart();
        minutes(5);

        assertThat(news).containsExactly(STARTED_SLEEP, STARTED_SLEEP);

        minutes(35);

        assertThat(posts(sonos)).containsExactly("ramp " + LOUNGE + " " + SLEEP_KEY);
        assertThat(posts(hue)).containsExactly("ramp " + LAMPS + " " + DUSK_KEY);
        assertThat(news).containsExactly(STARTED_SLEEP, STARTED_SLEEP, "ended SLEEP");
        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(hue.groups.get(LAMPS).on).isFalse();
        assertThat(sim.alive()).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("spoilt")
    void aWakeRisesAndEndsWithEachFadePostedOnce(Spoilt spoilt) {
        spoil(spoilt);
        startWake(wake());
        minutes(5);
        restart();
        minutes(5);

        assertThat(news).containsExactly(STARTED_WAKE, STARTED_WAKE);

        minutes(20);

        assertThat(posts(sonos)).containsExactly("ramp " + LOUNGE + " " + WAKE_KEY);
        assertThat(posts(hue)).containsExactly("ramp " + LAMPS + " " + WAKE_KEY);
        assertThat(news).containsExactly(STARTED_WAKE, STARTED_WAKE, "ended WAKE");
        assertThat(sonos.room("lounge").volume).isEqualTo(40);
        assertThat(sim.alive()).isEmpty();
        assertThat(alerts).isEmpty();
    }
}
