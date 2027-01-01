package org.gregochr.liminal.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service sends a state again when only what it does not know has changed (home-control ADR-0045). A session under
 * way does nothing about it: the values are the last ones heard.
 */
class UnknownOnlyUpdatesTest extends EngineFixture {

    private static final List<String> NAMES = List.of("brightness", "coordinator", "favourite", "members", "muted",
        "on", "online", "playback", "volume");

    private record Seen(List<String> speakers, List<String> lights, List<String> alerts, List<String> news) {
    }

    @BeforeEach
    void statesSayTheyKnowEverything() {
        sonos.unknown = List.of();
        hue.unknown = List.of();
    }

    private Seen seen() {
        return new Seen(List.copyOf(sonos.sent), List.copyOf(hue.sent), List.copyOf(alerts), List.copyOf(news));
    }

    private SessionView shown() {
        assertThat(engine.sessions(USER)).hasSize(1);
        return engine.sessions(USER).get(0);
    }

    /** Names, then nothing, then names again, each for long enough to be looked at more than once. */
    private void theServicesStopAndStartKnowing(int secondsEach) {
        for (List<String> names : List.of(NAMES, List.<String>of(), NAMES)) {
            sonos.unknown = names;
            hue.unknown = names;
            seconds(secondsEach);
        }
    }

    private void changesNothingButTheLevel(Seen before, SessionView view) {
        theServicesStopAndStartKnowing(40);

        assertThat(seen()).isEqualTo(before);
        assertThat(shown()).usingRecursiveComparison().ignoringFields("volume").isEqualTo(view);
        assertThat(shown().volume()).isBetween(Math.min(view.volume(), sonos.room("lounge").volume),
            Math.max(view.volume(), sonos.room("lounge").volume));
    }

    /** Short enough that the wait is not yet over by itself. */
    private void changesNothingWhileWaiting(Seen before, SessionView view, int secondsEach) {
        theServicesStopAndStartKnowing(secondsEach);

        assertThat(seen()).isEqualTo(before);
        assertThat(shown()).isEqualTo(view);
    }

    @Test
    void aSleepInTheMiddleOfItsFadeDoesNothing() {
        startSleep(sleep());
        minutes(5);
        assertThat(sonos.ramps).containsKey(LOUNGE);
        assertThat(hue.ramps).containsKey(LAMPS);

        changesNothingButTheLevel(seen(), shown());
    }

    @Test
    void aWakeInTheMiddleOfItsFadeDoesNothing() {
        startWake(wake());
        minutes(5);
        assertThat(sonos.ramps).containsKey(LOUNGE);
        assertThat(hue.ramps).containsKey(LAMPS);

        changesNothingButTheLevel(seen(), shown());
    }

    @Test
    void aSleepWaitingForItsMusicDoesNothing() {
        sonos.eventLag = Duration.ofMinutes(10);
        startSleep(sleep());
        seconds(3);
        assertThat(sonos.sent).hasSize(1);

        // A sleep gives the music 20 seconds to start.
        changesNothingWhileWaiting(seen(), shown(), 4);
    }

    @Test
    void aWakeWaitingForItsMusicDoesNothing() {
        sonos.after = line -> {
            if (line.contains("favourites")) {
                sonos.room("lounge").playback = "TRANSITIONING";
            }
        };
        startWake(wake());
        seconds(5);
        assertThat(applied("play")).hasSize(1);
        assertThat(sonos.ramps).isEmpty();

        // A wake gives music on its way a minute before it is sent again.
        changesNothingWhileWaiting(seen(), shown(), 12);
    }
}
