package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
}
