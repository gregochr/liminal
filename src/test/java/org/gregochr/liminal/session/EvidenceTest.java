package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Who acted is read from what was saved, not guessed from a level or a time. */
class EvidenceTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private void shutDownFor(Duration away) {
        engine.shutdown();
        sim.run(away);
    }

    private void startAgain() {
        engine = engine();
        engine.resume();
        seconds(1);
    }

    private void restartAfter(Duration away) {
        shutDownFor(away);
        startAgain();
    }

    private void wakeLounge(int rampMinutes) {
        startWake(wake(ONE, List.of(), 10, 40, rampMinutes));
    }

    private void silence() {
        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";
    }

    private void putOn(String favourite) {
        sonos.room("lounge").favourite = favourite;
        sonos.room("lounge").playback = "PLAYING";
    }

    @Test
    void musicWithNoNamePutOnOverAWakeIsNeverPlayedOver() {
        wakeLounge(20);
        minutes(2);

        putOn(null);
        minutes(3);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).containsExactly("Wake-up left alone");
    }

    @Test
    void anotherFavouriteForAMomentIsGivenTimeToBeOurs() {
        wakeLounge(20);
        minutes(2);

        putOn("radio_two");
        seconds(15);
        putOn("radio_one");
        minutes(1);
        silence();
        minutes(2);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void musicWithNoNamePutOnWhileOursIsSoughtIsNotPlayedOver() {
        wakeLounge(20);
        minutes(2);
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 100);
        silence();
        minutes(1);
        int tried = posts("/favourites/radio_one");

        putOn(null);
        minutes(5);

        assertThat(posts("/favourites/radio_one")).isLessThanOrEqualTo(tried + 1);
        assertThat(alerts).contains("Wake-up left alone").doesNotContain("Wake-up failed");
    }

    private int posts(String end) {
        return (int) sonos.sent.stream().filter(line -> line.endsWith(end)).count();
    }

    @Test
    void aStopAfterASleepIsOverNeverTouchesALightAlsoAfterARestart() {
        startSleep(sleep());
        minutes(45);
        hue.groups.get(LAMPS).on = true;

        engine.stopSleep(USER);
        restartAfter(Duration.ofSeconds(1));
        minutes(2);

        assertThat(hue.sent).noneMatch(line -> line.endsWith("/off"));
        assertThat(hue.groups.get(LAMPS).on).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLightWhoseFadeRanOutWhileLiminalWasAwayIsNotTouched(boolean commandForgotten) {
        startSleep(sleep());
        minutes(1);
        java.math.BigDecimal seen = hue.groups.get(LAMPS).brightness;
        shutDownFor(Duration.ZERO);
        if (commandForgotten) {
            hue.forget(LAMPS);
        }
        sim.run(Duration.ofMinutes(45));
        // Turned on again, at what it was last seen at: only the command says the fade is over.
        hue.groups.get(LAMPS).on = true;
        hue.groups.get(LAMPS).brightness = seen;
        int before = hue.sent.size();

        startAgain();
        minutes(5);

        assertThat(hue.sent).hasSize(before);
        assertThat(hue.groups.get(LAMPS).on).isTrue();
    }

    @Test
    void aLightSetSinceTheHueServiceRestartedIsNotTouched() {
        startSleep(sleep());
        minutes(1);
        shutDownFor(Duration.ofMinutes(1));
        hue.restart();
        hue.groups.get(LAMPS).brightness = new java.math.BigDecimal("100");
        int before = hue.sent.size();

        startAgain();
        minutes(45);

        assertThat(hue.sent).hasSize(before);
    }

    @Test
    void aVolumeSetWhileLiminalWasAwayIsNotUndoneByPostingTheFadeAgain() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        shutDownFor(Duration.ofMinutes(1));
        sonos.other(LOUNGE, "volume", FakeApi.JSON.createObjectNode().put("volume", 55));

        startAgain();
        minutes(40);

        assertThat(posts("/ramp")).isEqualTo(1);
        assertThat(applied("pause")).isEmpty();
        assertThat(sonos.room("lounge").volume).isEqualTo(55);
    }

    @Test
    void aPauseByTheDeckIsFoundThoughTheStateShowsItLate() {
        wakeLounge(1);
        minutes(3);
        sonos.eventLag = Duration.ofSeconds(8);

        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        minutes(3);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aCommandThatFailedIsNobodysWish() {
        wakeLounge(1);
        minutes(3);

        sonos.otherFails(LOUNGE, "pause");
        silence();
        minutes(2);

        assertThat(applied("play")).hasSize(2);
    }

    @Test
    void aSleepWhoseServiceRestartedBelowTheLastLevelSeenStillEndsInAPause() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        shutDownFor(Duration.ZERO);
        sonos.restart();
        sonos.room("lounge").volume = 1;
        sim.run(Duration.ofMinutes(40));

        startAgain();
        minutes(5);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aWakeGoesOnWhileTheServiceListsNoFavouritesToNameItsMusic() {
        wakeLounge(20);
        minutes(2);
        sonos.favouritesLate = Duration.ofMinutes(5);

        sonos.restart();
        minutes(25);

        assertThat(alerts).doesNotContain("Wake-up left alone", "Wake-up failed");
        assertThat(sonos.room("lounge").volume).isEqualTo(40);
    }

    @Test
    void aWakesLightsStopRisingThoughTheFirstCallWasRefused() {
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        seconds(20);
        hue.fail("/ramp", FakeApi.Fault.STALE, 30);

        engine.stopWake(USER, ALARM);
        minutes(3);

        assertThat(hue.ramps).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSecondPressCountsFromItsOwnTime(boolean workerFirst) {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.stopSleep(USER);
        seconds(10);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(10);
        putOn("radio_one");
        if (workerFirst) {
            // The worker may run before stop has returned.
            sim.eager(" stop ");
        }

        engine.stopSleep(USER);
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void aSecondPressIsToldOfItsOwnFailure() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1_000);

        engine.stopSleep(USER);
        minutes(5);
        engine.stopSleep(USER);
        minutes(5);
        // The third is asked in the same way as the second.
        engine.stopSleep(USER);
        minutes(5);

        assertThat(alerts).containsExactly("Could not stop", "Could not stop", "Could not stop");
    }

    @Test
    void theSameRoomsStartedAtOnceAfterAStopArePlayed() {
        startSleep(sleep());
        minutes(1);
        engine.stopSleep(USER);
        sim.runNow();

        startSleep(sleep());
        seconds(20);

        assertThat(applied("play")).hasSize(2);
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void whatAStopHasLandedIsNotSentAgainAfterARestart() {
        startSleep(sleep());
        minutes(1);
        engine.stopSleep(USER);
        seconds(20);
        assertThat(store.get(SLEEP_KEY).getLanded()).contains("sonos:lounge", "hue:" + LAMPS);
        putOn("radio_one");
        hue.groups.get(LAMPS).on = true;
        int pauses = applied("pause").size();

        restartAfter(Duration.ofMinutes(1));
        minutes(2);

        assertThat(applied("pause")).hasSize(pauses);
        assertThat(hue.groups.get(LAMPS).on).isTrue();
    }

    @Test
    void theLightsOfAStopThatHadNotLandedAreTurnedOffAfterARestart() {
        startSleep(sleep());
        minutes(1);
        hue.fail("/off", FakeApi.Fault.OFFLINE, 2);
        engine.stopSleep(USER);
        sim.runNow();

        restartAfter(Duration.ofSeconds(20));
        minutes(1);

        assertThat(hue.groups.get(LAMPS).on).isFalse();
    }

    @Test
    void aLaterChangeThatCouldNotBeWrittenIsTriedUntilItIs() {
        startSleep(sleep());
        minutes(1);
        store.failures = 4;

        engine.stopSleep(USER);
        minutes(2);

        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isNotNull();
        assertThat(store.get(SLEEP_KEY).getLanded()).contains("sonos:lounge");
    }

    @Test
    void aRoomLeftBehindIsStillWaitedForAfterARestart() {
        startSleep(sleep());
        minutes(1);
        sonos.room("bed1").online = false;
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(10);
        assertThat(store.get(SLEEP_KEY).getLeftOver()).startsWith("sonos:bed1=wake-7-");

        restartAfter(Duration.ofSeconds(1));
        // It comes back on its own, still playing what the sleep sent it.
        sonos.playing("radio_one", 12, "bed1");
        sonos.room("bed1").online = true;
        minutes(1);

        assertThat(sonos.room("bed1").playback).isEqualTo("PAUSED");
        // Once quiet it is no longer waited for, after another restart either.
        assertThat(store.get(SLEEP_KEY).getLeftOver()).isEmpty();
    }

    @Test
    void aPauseMadeWhileLiminalWasAwayEndsTheSearch() {
        wakeLounge(20);
        minutes(2);
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 4);
        silence();
        seconds(40);
        assertThat(store.get(WAKE_KEY).getLostAt()).isNotNull();
        shutDownFor(Duration.ofSeconds(1));
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        sim.run(Duration.ofMinutes(1));

        startAgain();
        minutes(3);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aWakeWhoseMusicWasOverWasNotMissed() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1_000);
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        minutes(11);
        assertThat(alerts).contains("Wake-up failed");

        restartAfter(Duration.ofSeconds(1));
        minutes(1);

        assertThat(alerts).contains("Wake-up failed").doesNotContain("Alarm missed", "Wake-up ended");
    }

    // The sleep is started as the wake reads what was last heard, at each such read in turn: between any two steps.
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6})
    void aWakeWhoseFirstRoomIsTakenGoesOnInTheOther(int read) {
        AtomicInteger reads = new AtomicInteger(Integer.MIN_VALUE);
        SessionPorts real = ports;
        ports = new SessionPorts(real.sonos(), real.hue(), service -> {
            if (reads.incrementAndGet() == read) {
                startSleep(sleep(ONE, List.of()));
                // Its fade has taken the wake's place before the wake looks again.
                sonos.cancel(LOUNGE, "replaced");
            }
            return real.followed().apply(service);
        }, real.clock(), real.nanos(), real.pause(), real.spawner());
        engine.shutdown();
        engine = engine();
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(2);

        reads.set(0);
        minutes(30);

        assertThat(sonos.room("bed1").volume).isEqualTo(40);
    }

    @Test
    void aSleepThatCouldNotBeSavedIsSaidOnce() {
        store.failures = 1_000;

        startSleep(sleep());
        minutes(40);

        assertThat(alerts).containsOnlyOnce("Sleep timer failed");
        store.failures = 0;
    }
}
