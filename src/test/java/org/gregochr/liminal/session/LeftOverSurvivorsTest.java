package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Rooms left over by a handover: one set of stop calls for each, and none given up by mistake. */
class LeftOverSurvivorsTest extends EngineFixture {

    private static final List<String> THREE = List.of("lounge", "bed1", "study");

    private static final String PAUSE_LOUNGE = "POST /v1/rooms/lounge/pause";

    private static SleepPlan sleeperTwo(long userId, String room) {
        return new SleepPlan(userId, List.of(room), "radio_one", List.of(), 30, "logarithmic");
    }

    private long lounge() {
        return sonos.sent.stream().filter(PAUSE_LOUNGE::equals).count();
    }

    @Test
    void aRoomLeftOverASecondTimeGetsNoSecondSetOfCalls() {
        startSleep(sleep(THREE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 1_000);
        startSleep(sleeperTwo(4, "study"));
        seconds(20);
        startSleep(sleeperTwo(5, "bed1"));
        seconds(10);
        long before = lounge();

        seconds(20);

        // One set of calls, one every two seconds.
        assertThat(lounge() - before).isBetween(8L, 12L);
    }

    @Test
    void aRoomSavedAsLeftOverTwiceIsPausedByOneSetOfCallsAfterARestart() {
        SleepPlan plan = sleep(List.of("lounge"), List.of());
        SavedSession record = Records.of(SessionId.sleep(USER, NOW), plan, NOW, NOW.plusSeconds(600));
        record.setPlayed("lounge");
        record.setLeftOver("sonos:lounge=sleep-4-1,sonos:lounge=sleep-5-1");
        store.saved.put(record.getSessionKey(), record);
        sonos.playing("radio_one", 20, "lounge");
        sonos.fail("/pause", FakeApi.Fault.STALE, 1_000);
        engine.resume();

        seconds(20);

        assertThat(lounge()).isBetween(8L, 12L);
    }

    @Test
    void aStoppedWakeWhoseOtherRoomIsTakenStillPausesTheRoomItKeeps() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 3);
        engine.stopWake(USER, ALARM);
        seconds(1);
        sonos.slow("/favourites/radio_one", 8);

        startSleep(sleep(List.of("bed1"), List.of()));
        minutes(2);

        assertThat(applied("pause")).contains("pause lounge");
    }

    @Test
    void aRoomLeftOverIsPausedThoughAnotherClientHasUsedItBefore() {
        // In the service's listing from before the session: no business of a room that is left over.
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);

        startSleep(sleeperTwo(4, "bed1"));
        minutes(2);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(alerts).doesNotContain("Could not stop");
    }

    @Test
    void aRoomLeftOverWaitsForItsOwnNewerSessionNotForWhicheverComesFirst() {
        Instant now = NOW;
        SavedSession other = Records.of(SessionId.sleep(5, now.plusSeconds(2)), sleeperTwo(5, "study"),
            now.plusSeconds(2), now.plusSeconds(600));
        other.setMusicStartedAt(now.plusSeconds(3));
        SavedSession newer = Records.of(SessionId.wake(ALARM, now.plusSeconds(1)),
            wake(List.of("bed1"), List.of(), 10, 40, 20), now.plusSeconds(1), now.plusSeconds(600));
        SavedSession older = Records.of(SessionId.sleep(USER, now), sleep(List.of("lounge"), List.of()), now,
            now.plusSeconds(600));
        older.setPlayed("lounge");
        older.setLeftOver("sonos:lounge=" + newer.getSessionKey());
        List.of(older, newer, other).forEach(record -> store.saved.put(record.getSessionKey(), record));
        // Still grouped with the newer session's room, which has not got its music going.
        sonos.playing("radio_one", 20, "lounge", "bed1");
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1_000);
        engine.resume();

        seconds(90);

        assertThat(alerts).doesNotContain("Could not stop");
    }
}
