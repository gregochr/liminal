package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** How a session ends: nothing waits for ever, and a person is never overridden. */
class EndActionsTest extends EngineFixture {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    /** Breaks the fade twice, so that the end action is due at the fade's end. */
    private void broken() {
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        seconds(10);
    }

    private void brokenSleep() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        broken();
    }

    @Test
    void aVolumeSomebodyHasChangedSinceMeansNoPause() {
        brokenSleep();
        sonos.room("lounge").volume = 12;

        minutes(40);

        assertThat(applied("pause")).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void otherMusicPutOnSinceMeansNoPause() {
        brokenSleep();
        sonos.room("lounge").favourite = "radio_two";

        minutes(40);

        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aVolumeSomebodyHasChangedSinceMeansNoTargetVolume() {
        startWake(wake(BOTH, List.of(), 10, 40, 20));
        minutes(1);
        broken();
        sonos.room("lounge").volume = 5;

        minutes(40);

        assertThat(applied("volume lounge")).isEmpty();
        assertThat(applied("volume bed1")).containsExactly("volume bed1 40");
    }

    @Test
    void aRoomThatFailsNeverStopsTheOtherGettingItsVolume() {
        startWake(wake(BOTH, List.of(), 10, 40, 20));
        minutes(1);
        broken();
        sonos.fail("lounge/volume", FakeApi.Fault.OFFLINE, 1000);

        minutes(40);

        assertThat(applied("volume bed1")).containsExactly("volume bed1 40");
        assertThat(alerts).containsExactly("Fade did not finish");
    }

    @Test
    void aSleepsPauseIsStillTriedTwentyFiveMinutesAfterItsEnd() {
        brokenSleep();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 98);

        minutes(55);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aStalePauseWasNotAppliedAndIsSentAgain() {
        brokenSleep();
        sonos.fail("/pause", FakeApi.Fault.STALE, 3);

        minutes(40);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/pause")).hasSize(4);
        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(alerts).isEmpty();
    }

    @Test
    void lightsTurnedOffByHandStayOff() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(1);

        hue.cancel(LAMPS, "external-change");
        minutes(40);

        assertThat(hue.sent).containsExactly("POST /v1/rooms/lamps/ramp");
        assertThat(alerts).isEmpty();
    }

    @Test
    void theSameReasonOnASpeakerIsNotAPerson() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        sonos.cancel(LOUNGE, "external-change");
        minutes(1);

        assertThat(applied("ramp ")).hasSize(2);
    }

    @Test
    void aRoomSomebodyHasRegroupedIsNotPausedAtTheEnd() {
        brokenSleep();
        sonos.group("lounge", "study");

        minutes(40);

        assertThat(applied("pause")).isEmpty();
    }
}
