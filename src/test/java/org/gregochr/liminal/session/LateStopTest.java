package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A stop after a wake has finished, and what is left to do at the very end of one. */
class LateStopTest extends EngineFixture {

    private void finishedWake() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(25);
        assertThat(engine.sessions(USER)).isEmpty();
    }

    private long pauses() {
        return sonos.sent.stream().filter(line -> line.endsWith("/pause")).count();
    }

    @ParameterizedTest
    @CsvSource({"as it was left, 10, 1", "as it was left, 70, 0", "other music, 10, 0", "regrouped, 10, 0",
        "stopped by hand, 10, 0"})
    void aLateStopPausesOnlyAWakeThatIsStillPlaying(String then, int minutesLater, int pauses) {
        finishedWake();
        switch (then) {
            case "other music" -> {
                sonos.room("lounge").favourite = "radio_two";
                sonos.room("bed1").favourite = "radio_two";
            }
            case "regrouped" -> sonos.group("lounge", "bed1", "study");
            case "stopped by hand" -> {
                sonos.room("lounge").playback = "PAUSED";
                sonos.room("bed1").playback = "PAUSED";
            }
            default -> {
            }
        }
        minutes(minutesLater);

        engine.stopWake(USER, ALARM);
        minutes(1);

        // The second room of the group may be sent one too: the state still shows it playing just after the first.
        assertThat(pauses() > 0).isEqualTo(pauses > 0);
    }

    @Test
    void aWakesIdentityIsItsAlarmAndWhenItWasDue() {
        startWake(wake());
        seconds(1);

        assertThat(store.saved).containsOnlyKeys(SessionId.wake(ALARM, NOW).musicKey());
    }

    @Test
    void theEndOfASleepWaitsForARoomThatIsOffline() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(26);
        sonos.room("lounge").online = false;
        minutes(4);
        assertThat(applied("pause")).isEmpty();

        sonos.room("lounge").online = true;
        seconds(20);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aFadeTakenUpIsStillFinishedAtItsOwnEnd() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        Instant end = sonos.ramps.get(LOUNGE).endAt();
        engine.shutdown();
        minutes(10);
        engine = engine();
        engine.resume();
        seconds(10);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);

        sim.run(Duration.between(sim.clock.instant(), end).plusSeconds(1));

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aSessionTakenUpInAGroupThatHasGrownKeepsToItsOwnRooms() {
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.group("lounge", "study");
        engine.shutdown();
        seconds(1);
        engine = engine();

        engine.resume();
        minutes(1);
        engine.stopWake(USER, ALARM);
        minutes(1);

        assertThat(sonos.sent).noneMatch(line -> line.contains("/study/"));
    }

    @Test
    void aPlayThatTakesAWhileToShowIsNotSentAgain() {
        sonos.after = line -> {
            if (line.endsWith("radio_one")) {
                sonos.room("lounge").playback = "TRANSITIONING";
                sim.clock.instant();
            }
        };
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        seconds(10);
        sonos.room("lounge").playback = "PLAYING";
        minutes(1);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void theLightsAreTurnedOffAgainIfTheFirstTimeIsRefused() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.cancel(LAMPS, "deleted");
        hue.fail("/off", FakeApi.Fault.OFFLINE, 2);

        engine.stopSleep(USER);
        minutes(1);

        assertThat(hue.done).contains("off " + LAMPS);
    }
}
