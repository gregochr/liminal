package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What drops a stop, what does not, and what the caller learns. */
class StopRulesTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private void finishedWake() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(30);
    }

    private StopOutcome stopWake(int seconds) {
        CompletableFuture<StopOutcome> outcome = engine.stopWake(USER, ALARM);
        seconds(seconds);
        assertThat(outcome).isDone();
        return outcome.join();
    }

    private StopOutcome stopSleep() {
        CompletableFuture<StopOutcome> outcome = engine.stopSleep(USER);
        seconds(5);
        return outcome.getNow(null);
    }

    @Test
    void stoppingNothingSaysSo() {
        engine.resume();

        assertThat(stopSleep()).isEqualTo(StopOutcome.NO_SESSION);
    }

    @Test
    void aLateStopOfTheSessionsMusicPausesIt() {
        finishedWake();

        assertThat(stopWake(5)).isEqualTo(StopOutcome.STOPPING);
        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void otherMusicDropsALateStopAndSaysSo() {
        finishedWake();
        sonos.room("lounge").favourite = "radio_two";

        assertThat(stopWake(5)).isEqualTo(StopOutcome.OTHER_MUSIC);
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aRegroupedRoomDropsALateStopAndSaysSo() {
        finishedWake();
        sonos.group("lounge", "study");
        sonos.room("lounge").playback = "PLAYING";

        assertThat(stopWake(5)).isEqualTo(StopOutcome.REGROUPED);
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aQuietRoomDropsALateStopAndSaysSo() {
        finishedWake();
        sonos.room("lounge").playback = "PAUSED";

        assertThat(stopWake(5)).isEqualTo(StopOutcome.QUIET);
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aLateStopReadsAgainUntilItCan() {
        finishedWake();
        sonos.down = true;
        CompletableFuture<StopOutcome> outcome = engine.stopWake(USER, ALARM);
        seconds(30);
        assertThat(outcome).isNotDone();

        sonos.down = false;
        seconds(10);

        assertThat(outcome.join()).isEqualTo(StopOutcome.STOPPING);
        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aLateStopThatCannotReadInAMinuteIsPushed() {
        finishedWake();
        sonos.down = true;

        assertThat(stopWake(70)).isEqualTo(StopOutcome.COULD_NOT_STOP);
        assertThat(alerts).containsExactly("Could not stop");
    }

    @Test
    void aLateStopWaitsOutATransition() {
        finishedWake();
        sonos.room("lounge").playback = "TRANSITIONING";
        CompletableFuture<StopOutcome> outcome = engine.stopWake(USER, ALARM);
        seconds(20);
        assertThat(outcome).isNotDone();

        sonos.room("lounge").playback = "PLAYING";
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aSleepCanBeStoppedLateTooAndItsLightsAreLeft() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(45);
        sonos.room("lounge").playback = "PLAYING";
        List<String> lights = List.copyOf(hue.sent);

        assertThat(stopSleep()).isEqualTo(StopOutcome.STOPPING);
        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(hue.sent).isEqualTo(lights);
    }

    @Test
    void aSleepCannotBeStoppedAnHourAfterItEnded() {
        engine.resume();
        startSleep(sleep(ONE, List.of()));
        minutes(95);
        sonos.room("lounge").playback = "PLAYING";

        assertThat(stopSleep()).isEqualTo(StopOutcome.NO_SESSION);
    }

    @Test
    void aStopCoversEveryRoomThatWasSentThePlay() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.group("bed1");
        sonos.room("bed1").playback = "PLAYING";

        engine.stopWake(USER, ALARM);
        seconds(10);

        assertThat(applied("pause")).containsExactlyInAnyOrder("pause lounge", "pause bed1");
    }

    @Test
    void pressingStopAgainAddsNoCalls() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1000);

        for (int press = 0; press < 5; press++) {
            engine.stopSleep(USER);
        }
        minutes(2);

        // One every two seconds for a minute, whatever was pressed.
        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/pause")).hasSizeBetween(30, 33);
        assertThat(alerts).containsExactly("Could not stop");
    }

    @Test
    void nothingButCouldNotStopIsPushedAfterAStop() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1000);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(30);

        engine.stopWake(USER, ALARM);
        minutes(20);

        assertThat(alerts).isEmpty();
    }

    @Test
    void whatASessionWasAboutToSayWhenItWasStoppedIsNotPushed() {
        sonos.room("study").online = false;
        boolean[] stopped = {false};
        sonos.before = line -> {
            // The wake is reading the rooms, and is about to find one of them missing.
            if (!stopped[0] && line.endsWith("/v1/state")) {
                stopped[0] = true;
                engine.stopWake(USER, ALARM);
            }
        };

        startWake(wake(List.of("lounge", "study"), List.of(), 10, 40, 20));
        minutes(5);

        assertThat(stopped[0]).isTrue();
        assertThat(alerts).isEmpty();
    }

    @Test
    void theCallsGoOutBeforeTheStopIsSaved() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);

        engine.stopSleep(USER);

        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isNull();
        seconds(5);
        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isNotNull();
        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void theWallClockBeingPutForwardDoesNotCutAStopShort() {
        AtomicReference<Duration> ahead = new AtomicReference<>(Duration.ZERO);
        Clock jumping = new Clock() {
            @Override
            public Instant instant() {
                return sim.clock.instant().plus(ahead.get());
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        ports = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), jumping, ports.nanos(), sim, sim);
        engine = engine();
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 5);

        engine.stopSleep(USER);
        seconds(1);
        ahead.set(Duration.ofHours(1));
        seconds(20);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSecondPressWhileTheFirstIsStillTryingIsToldItIsStopping() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1000);
        engine.stopSleep(USER);
        seconds(5);

        assertThat(stopSleep()).isEqualTo(StopOutcome.STOPPING);
    }

    @Test
    void aStopLeavesARoomItNeverSentAPlayAlone() {
        sonos.room("bed1").online = false;
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.room("bed1").online = true;
        sonos.playing("radio_one", 20, "bed1");
        engine.stopWake(USER, ALARM);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aRegroupedRoomIsWhatIsSaidThoughAnotherIsOnlyQuiet() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(30);
        sonos.group("lounge", "study");
        sonos.room("lounge").playback = "PLAYING";
        sonos.group("bed1");
        sonos.room("bed1").playback = "PAUSED";

        assertThat(stopWake(10)).isEqualTo(StopOutcome.REGROUPED);
    }
}
