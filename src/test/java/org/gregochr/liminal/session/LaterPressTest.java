package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What Stop pressed again does: it is never more than the first press was. */
class LaterPressTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> LAMP = List.of(LAMPS);

    private long offs() {
        return hue.sent.stream().filter(line -> line.endsWith("/off")).count();
    }

    private void lightTurnedOnByAPerson() {
        hue.groups.get(LAMPS).on = true;
    }

    /** A sleep over long ago, its lamp since turned on, and a sonos-service that cannot be reached. */
    private long finishedSleepWithAMusicStopThatGoesOnTrying() {
        startSleep(sleep(ONE, LAMP));
        minutes(45);
        lightTurnedOnByAPerson();
        sonos.down = true;
        return offs();
    }

    private void press() {
        engine.stopSleep(USER);
        seconds(5);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    void pressingAgainAfterASleepIsOverNeverTouchesALight(int presses) {
        long before = finishedSleepWithAMusicStopThatGoesOnTrying();

        for (int press = 0; press < presses; press++) {
            press();
        }

        assertThat(offs()).isEqualTo(before);
        assertThat(store.get(SLEEP_KEY).isStopLights()).isFalse();
    }

    @Test
    void norDoesItAfterARestart() {
        long before = finishedSleepWithAMusicStopThatGoesOnTrying();
        press();
        engine.shutdown();
        seconds(1);
        engine = engine();
        engine.resume();
        seconds(5);

        press();

        assertThat(offs()).isEqualTo(before);
    }

    @Test
    void aLaterPressLooksAtAFinishedSleepsRoomAsLateAsTheFirstDid() {
        startSleep(sleep(ONE, List.of()));
        minutes(45);
        // Only a stop of a running session pauses a room that is about to play.
        sonos.playing("radio_one", 20, "lounge");
        sonos.room("lounge").playback = "TRANSITIONING";
        sonos.sent.clear();

        press();
        press();

        assertThat(sonos.sent).isEmpty();
    }

    private void runningSleep() {
        startSleep(sleep(ONE, LAMP));
        minutes(5);
    }

    @Test
    void aLampThatARunningSleepsStopCouldNotTurnOffIsStillOwedToALaterPress() {
        runningSleep();
        hue.down = true;
        press();
        minutes(2);
        assertThat(alerts).containsExactly("Could not stop");
        hue.down = false;
        long before = offs();

        press();

        assertThat(offs()).isEqualTo(before + 1);
        assertThat(hue.groups.get(LAMPS).on).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLampTheFirstPressTurnedOffIsNotTurnedOffAgain(boolean restarted) {
        runningSleep();
        sonos.down = true;
        press();
        assertThat(hue.groups.get(LAMPS).on).isFalse();
        lightTurnedOnByAPerson();
        long before = offs();
        if (restarted) {
            engine.shutdown();
            seconds(1);
            engine = engine();
            engine.resume();
            seconds(5);
        }

        press();
        press();

        assertThat(offs()).isEqualTo(before);
        assertThat(hue.groups.get(LAMPS).on).isTrue();
    }

    @Test
    void aWakeWhoseMusicIsOverIsStillAtWorkWhileItsLightsFade() {
        startWake(wake(ONE, LAMP, 10, 40, 20));
        minutes(1);
        sonos.playing("radio_two", 20, "lounge");
        minutes(2);
        hue.sent.clear();

        engine.stopWake(USER, ALARM);
        seconds(10);

        assertThat(hue.sent).contains("DELETE /v1/rooms/lamps/ramp");
        assertThat(store.get(WAKE_KEY).isStopLights()).isTrue();
    }

    @Test
    void aRoomBeingQuietenedDoesNotMakeAFinishedSessionLiveAgain() {
        SessionState finished = SessionState.of(ONE, LAMP).enlist(1).partEnded(NOW);

        SessionState quietening = finished.ask(Map.of("sonos:lounge",
            new Stops.Reason(Stopping.Mode.LEFTOVER, null)));

        assertThat(quietening.live()).isFalse();
        assertThat(quietening.atWork()).isFalse();
        assertThat(quietening.running()).isTrue();
        assertThat(quietening.quietingEnded(NOW.plusSeconds(5)).running()).isFalse();
        assertThat(quietening.quietingEnded(NOW.plusSeconds(5)).endedAt()).isEqualTo(NOW);
    }

    /** A running sleep's stop whose pause has not yet been applied: its parts are over, its thread still trying. */
    private void stopStillTrying() {
        startSleep(sleep(ONE, List.of()));
        minutes(5);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 5);
        press();
        assertThat(applied("pause")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nothing can be named", "it is about to play", "it cannot be read"})
    void aSecondPressDoesNotWeakenALiveStopThatIsStillTrying(String then) {
        stopStillTrying();
        switch (then) {
            case "nothing can be named" -> sonos.favouritesFrom = Instant.MAX;
            case "it is about to play" -> sonos.room("lounge").playback = "TRANSITIONING";
            default -> sonos.listed = false;
        }

        engine.stopSleep(USER);
        seconds(30);

        assertThat(applied("pause")).contains("pause lounge");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aPressAfterALiveStopHasLandedLeavesOtherMusicAlone() {
        startSleep(sleep(ONE, List.of()));
        minutes(5);
        press();
        sonos.playing("radio_two", 20, "lounge");
        sonos.sent.clear();

        press();

        assertThat(sonos.sent).isEmpty();
    }

    private static Map<String, Stops.Reason> asked(Stopping.Mode mode) {
        return Map.of("sonos:lounge", new Stops.Reason(mode, null));
    }

    private static Stopping.Mode inForce(Stops stops) {
        return stops.working().get("sonos:lounge").mode();
    }

    @Test
    void aPressAsAThreadFinishesIsGoneRoundForAsItWasPressed() {
        Stops trying = Stops.NONE.asked(asked(Stopping.Mode.LIVE)).trying("sonos:lounge")
            .asked(asked(Stopping.Mode.LATE));

        assertThat(inForce(trying)).isEqualTo(Stopping.Mode.LIVE);
        assertThat(inForce(trying.done("sonos:lounge"))).isEqualTo(Stopping.Mode.LATE);
        assertThat(trying.done("sonos:lounge").trying("sonos:lounge").done("sonos:lounge").working()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"LIVE, LIVE, LIVE, LIVE", "LATE, LIVE, LIVE, LIVE", "LEFTOVER, LATE, LATE, LATE",
        "LIVE, LEFTOVER, LEFTOVER, LATE", "LIVE, LATE, LIVE, LATE", "LEFTOVER, LIVE, LIVE, LIVE"})
    void whatIsAskedDuringARoundCombines(Stopping.Mode first, Stopping.Mode second, Stopping.Mode now,
            Stopping.Mode next) {
        Stops stops = Stops.NONE.asked(asked(first)).trying("sonos:lounge").asked(asked(second));

        assertThat(inForce(stops)).isEqualTo(now);
        // And what waits for the next round is never weakened either.
        assertThat(inForce(stops.asked(asked(Stopping.Mode.LATE)).done("sonos:lounge")))
            .isEqualTo(next);
    }

    @Test
    void aLampsPressIsKeptWithWhenItWasPressedInOneStep() {
        Session session = new Session(SessionId.sleep(USER, NOW), sleep(ONE, LAMP),
            Records.of(SessionId.sleep(USER, NOW), sleep(ONE, LAMP), NOW, NOW),
            new SessionContext(ports, (user, title, body) -> { }, null, store));

        session.pressed(NOW, true);

        assertThat(session.record().getStoppedAt()).isEqualTo(NOW);
        assertThat(session.record().isStopLights()).isTrue();
    }

    @Test
    void aRestoredSessionIsNotSavedAsOverBeforeItsPartsAreCounted() {
        startSleep(sleep(List.of("lounge", "bed1"), LAMP));
        minutes(5);
        engine.shutdown();
        seconds(1);
        // A room a newer session had left behind, which is quiet: its thread is done as soon as it starts.
        store.saved.get(SLEEP_KEY).setLeftOver("sonos:bed1=sleep-9-1");
        store.saved.get(SLEEP_KEY).setPlayed("");
        sonos.group("bed1");
        sonos.room("bed1").playback = "PAUSED";
        sim.eager(" stop ");
        engine = engine();

        engine.resume();
        seconds(10);

        assertThat(store.get(SLEEP_KEY).getLeftOver()).isEmpty();
        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNull();
    }

    @Test
    void theEndOfALaterStopIsToldWithoutSayingAgainWhenTheSessionEnded() {
        startSleep(sleep(ONE, List.of()));
        minutes(45);
        Instant ended = store.get(SLEEP_KEY).getEndedAt();
        progress.clear();
        news.clear();

        press();

        assertThat(progress).hasSize(1);
        assertThat(news).isEmpty();
        assertThat(store.get(SLEEP_KEY).getEndedAt()).isEqualTo(ended);
    }
}
