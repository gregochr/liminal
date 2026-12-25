package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What the screens are told of a stop that gave up, and of when a session that is over really ended. */
class UnstoppedTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final String HALL = "zones/hall";

    /** A wake that is over, its music still playing, whose stop has given up. */
    private void gaveUp() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(30);
        sonos.down = true;
        engine.stopWake(USER, ALARM);
        seconds(70);
    }

    private Shown only() {
        List<Shown> shown = engine.shown(USER);
        assertThat(shown).hasSize(1);
        return shown.getFirst();
    }

    @Test
    void theRoomAStopGaveUpOnIsNamedUntilALaterPressStopsIt() {
        assertThat(engine.unstopped(USER)).isEmpty();
        gaveUp();

        assertThat(engine.unstopped(USER)).containsExactly("sonos:lounge");
        assertThat(engine.unstopped(USER + 1)).isEmpty();
        sonos.down = false;
        engine.stopWake(USER, ALARM);
        // Still so until it has landed.
        assertThat(engine.unstopped(USER)).containsExactly("sonos:lounge");
        seconds(30);

        assertThat(engine.unstopped(USER)).isEmpty();
    }

    @Test
    void theScreensAreToldWhenAStopGivesUp() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(30);
        sonos.down = true;
        engine.stopWake(USER, ALARM);
        seconds(30);
        int before = progress.size();
        seconds(40);

        assertThat(progress.size()).isGreaterThan(before);
    }

    @Test
    void aNewSessionInThatRoomTakesItOver() {
        gaveUp();
        sonos.down = false;

        startSleep(sleep(ONE, List.of()));

        assertThat(engine.unstopped(USER)).isEmpty();
    }

    @Test
    void itGoesWhenTheSessionLeavesTheListAfterItsHour() {
        gaveUp();

        minutes(61);

        assertThat(engine.unstopped(USER)).isEmpty();
    }

    @Test
    void afterARestartTheStopIsTriedAgainAndIfItGivesUpItIsNamedAgain() {
        gaveUp();
        engine.shutdown();

        engine = engine();
        engine.resume();
        seconds(70);

        assertThat(engine.unstopped(USER)).containsExactly("sonos:lounge");
    }

    @Test
    void lightsThatCouldNotBeTurnedOffAreTriedAgainByALaterPressAfterTheSessionIsOver() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(5);
        hue.down = true;
        engine.stopSleep(USER);
        seconds(70);
        assertThat(engine.unstopped(USER)).containsExactly("hue:" + LAMPS);
        hue.down = false;

        engine.stopSleep(USER);
        seconds(30);

        assertThat(engine.unstopped(USER)).isEmpty();
    }

    @Test
    void aSleepOfLightsAloneKeepsItsPlaceUntilAStopOfThemWorks() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(5);
        hue.down = true;
        engine.stopSleep(USER);
        seconds(70);
        assertThat(only().progress()).isEqualTo(Shown.Progress.ENDED);
        hue.down = false;

        engine.stopSleep(USER);
        seconds(30);

        assertThat(hue.groups.get(LAMPS).on).isFalse();
        assertThat(engine.shown(USER)).isEmpty();
    }

    @Test
    void aSleepWhoseRoomsAWakeTookKeepsItsPlaceWhileALightIsNotOff() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(5);
        hue.down = true;
        engine.stopSleep(USER);
        seconds(70);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(10);

        assertThat(engine.shown(USER)).extracting(shown -> shown.view().id().kind())
            .containsExactlyInAnyOrder(SessionKind.SLEEP, SessionKind.WAKE);
        hue.down = false;
        engine.stopSleep(USER);
        seconds(30);
        assertThat(engine.shown(USER)).extracting(shown -> shown.view().id().kind())
            .containsExactly(SessionKind.WAKE);
    }

    /** A sleep over, whose stop turned one lamp off and gave up on the other, the first since turned on again. */
    private void oneLampOffAndOnAgain() {
        startSleep(sleep(ONE, List.of(LAMPS, HALL)));
        minutes(5);
        hue.fail(HALL + "/off", FakeApi.Fault.OFFLINE, 10_000);
        engine.stopSleep(USER);
        seconds(70);
        assertThat(engine.unstopped(USER)).containsExactly("hue:" + HALL);
        assertThat(hue.groups.get(LAMPS).on).isFalse();
        hue.groups.get(LAMPS).on = true;
    }

    @Test
    void aLaterPressLeavesTheLampThatDidGoOffAsThePersonHasSinceSetIt() {
        oneLampOffAndOnAgain();

        engine.stopSleep(USER);
        seconds(10);
        // And again while the other is still being tried.
        engine.stopSleep(USER);
        seconds(70);

        assertThat(hue.groups.get(LAMPS).on).isTrue();
        assertThat(engine.unstopped(USER)).containsExactly("hue:" + HALL);
    }

    @Test
    void aRestartStraightAfterTheLaterPressLeavesItAloneToo() {
        oneLampOffAndOnAgain();
        hue.down = true;
        engine.stopSleep(USER);
        sim.runNow();
        engine.shutdown();
        hue.down = false;

        engine = engine();
        engine.resume();
        seconds(70);

        assertThat(hue.groups.get(LAMPS).on).isTrue();
        assertThat(engine.unstopped(USER)).containsExactly("hue:" + HALL);
    }

    @Test
    void aSessionCutShortSaysWhenItReallyEndedNotWhenItWasToEnd() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(5);
        assertThat(only().view().endAt()).isAfter(sim.clock.instant());
        sonos.down = true;

        engine.stopWake(USER, ALARM);
        minutes(3);

        assertThat(only().progress()).isEqualTo(Shown.Progress.ENDED);
        Instant ended = only().view().endAt();
        assertThat(ended).isBefore(sim.clock.instant().minus(Duration.ofMinutes(1)))
            .isAfter(NOW.plus(Duration.ofMinutes(5)));

        engine.stopWake(USER, ALARM);
        seconds(10);

        assertThat(only().progress()).isEqualTo(Shown.Progress.STOPPING);
        assertThat(only().view().endAt()).isEqualTo(ended);
    }
}
