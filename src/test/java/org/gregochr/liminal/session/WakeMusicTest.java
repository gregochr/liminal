package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What a wake keeps of its music's start, loss and return. */
class WakeMusicTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private SavedSession record() {
        return store.get(WAKE_KEY);
    }

    private void silence() {
        sonos.cancel(LOUNGE, "restart");
        sonos.room("lounge").playback = "STOPPED";
    }

    private void wake(int minutes) {
        startWake(wake(ONE, List.of(), 10, 40, minutes));
        seconds(30);
    }

    @Test
    void aWakeThatNeverSoundsIsNeverSaidToHaveStarted() {
        sonos.room("lounge").online = false;

        wake(20);
        minutes(12);

        assertThat(record().getMusicStartedAt()).isNull();
        assertThat(alerts).contains("Wake-up failed").doesNotContain("Wake-up ended");
        assertThat(applied("ramp ")).isEmpty();
    }

    @Test
    void theEndIsTenMinutesOnWhereTheFadeIsShorter() {
        wake(2);

        assertThat(record().getEndsAt()).isEqualTo(record().getMusicStartedAt().plus(Duration.ofMinutes(10)));
    }

    @Test
    void lostMusicThatComesBackClearsItsLossAndLeavesALaterEndAlone() {
        wake(30);
        Instant end = record().getEndsAt();
        minutes(1);

        silence();
        minutes(2);

        assertThat(record().getLosses()).isEqualTo(1);
        assertThat(record().getLostAt()).isNull();
        assertThat(record().getEndsAt()).isEqualTo(end);
        assertThat(applied("play")).hasSize(2);
    }

    @Test
    void lostMusicThatComesBackNearTheEndIsKeptForTenMinutesMore() {
        wake(2);
        minutes(8);
        Instant end = record().getEndsAt();

        silence();
        minutes(2);

        assertThat(record().getEndsAt()).isAfter(end.plus(Duration.ofMinutes(8)));
    }

    @Test
    void aSecondLossIsNotMarkedAsOneStillToBeGotBack() {
        wake(30);
        silence();
        minutes(2);
        silence();
        minutes(2);

        assertThat(record().getLosses()).isEqualTo(2);
        assertThat(record().getLostAt()).isNull();
        assertThat(alerts).contains("Wake-up music stopped");
        assertThat(applied("play")).hasSize(2);
    }

    @Test
    void musicThatCannotBeGotBackIsStillMarkedAsLost() {
        wake(30);
        sonos.room("lounge").online = true;
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1_000);

        silence();
        minutes(20);

        assertThat(record().getLostAt()).isNotNull();
        assertThat(alerts).contains("Wake-up failed");
        assertThat(sim.alive()).isEmpty();
    }
}
