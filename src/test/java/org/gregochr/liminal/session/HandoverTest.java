package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A newer session takes only what it uses, per room and per light, also for the same owner. */
class HandoverTest extends EngineFixture {

    private static final String HALL = "zones/hall";

    @Test
    void theRoomTheOlderSleepKeepsIsPaused() {
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);

        startWake(wake(List.of("bed1"), List.of(), 10, 40, 20));
        minutes(2);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
    }

    @Test
    void theLightsTheOlderSessionKeepsGoOn() {
        startSleep(sleep(List.of("lounge"), List.of(LAMPS, HALL)));
        minutes(1);

        startWake(wake(List.of("lounge"), List.of(LAMPS), 10, 40, 20));
        minutes(45);

        assertThat(hue.done).contains("ramp-end " + HALL).doesNotContain("off " + LAMPS);
    }

    @Test
    void aSharedLightIsNeverTurnedOffByTheOlderSession() {
        hue.fail("/ramp", FakeApi.Fault.OFFLINE, 1);
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);

        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(60);

        assertThat(hue.done).doesNotContain("off " + LAMPS);
    }

    @Test
    void aStopUnderWayKeepsTheRoomsTheNewSessionDoesNotTake() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 3);
        engine.stopSleep(USER);
        seconds(1);

        engine.startSleep(sleep(List.of("bed1"), List.of()));
        minutes(2);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
    }

    @Test
    void anOwnersSecondSleepInOtherRoomsLeavesTheFirstToFinish() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        engine.startSleep(sleep(List.of("bed1"), List.of()));
        minutes(1);

        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE, BED);
        engine.stopSleep(USER);
        seconds(10);

        assertThat(applied("pause")).containsExactlyInAnyOrder("pause lounge", "pause bed1");
    }

    @Test
    void theSameRoomsGoWhollyToTheNewerSession() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        engine.startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        assertThat(engine.sessions(USER)).hasSize(1);
        assertThat(applied("pause")).isEmpty();
    }
}
