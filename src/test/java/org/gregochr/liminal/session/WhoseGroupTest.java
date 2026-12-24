package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The group is ours when no room in it that is online is one we did not choose. */
class WhoseGroupTest extends EngineFixture {

    private static final String PLAY_NOW = "play lounge [lounge] 10";

    private void offlineButStillGrouped() {
        sonos.group("lounge", "bed1");
        sonos.room("bed1").online = false;
    }

    @Test
    void anOfflineRoomStillInTheGroupNeverBlocksTheWake() {
        offlineButStillGrouped();

        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(2);

        assertThat(applied("volume lounge 10")).isNotEmpty();
        assertThat(sonos.done).contains("play lounge [lounge]");
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(applied("ramp ")).hasSize(1);
        assertThat(alerts).containsExactly("Wake-up rooms missing");
    }

    @Test
    void aSleepWithAnOfflineRoomStillInItsGroupPlaysWithoutRegrouping() {
        offlineButStillGrouped();

        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);

        assertThat(sonos.done).containsExactly("play lounge [lounge]", "ramp rooms/lounge " + SLEEP_KEY);
    }

    @Test
    void aChosenRoomThatDropsOutDoesNotMakeTheGroupSomebodyElses() {
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);
        sonos.room("bed1").online = false;

        sonos.endRamp(LOUNGE, "cancelled", "external-change");
        minutes(1);

        assertThat(applied("ramp ")).hasSize(2);
        assertThat(alerts).isEmpty();
    }

    @Test
    void anOfflineStrangerInTheGroupDoesNotCount() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.group("lounge", "study");
        sonos.room("study").online = false;

        sonos.endRamp(LOUNGE, "cancelled", "external-change");
        minutes(1);

        assertThat(applied("ramp ")).hasSize(2);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aWakeWhoseRoomsSomebodyRegroupsIsLeftAlone() {
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.group("lounge", "study");
        sonos.room("lounge").playback = "PLAYING";
        List<String> before = List.copyOf(sonos.sent);

        minutes(30);

        assertThat(sonos.sent).isEqualTo(before).contains("POST /v1/rooms/lounge/favourites/radio_one");
        assertThat(sonos.done).contains(PLAY_NOW);
        assertThat(alerts).containsExactly("Wake-up left alone");
    }
}
