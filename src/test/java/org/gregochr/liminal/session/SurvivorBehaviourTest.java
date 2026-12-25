package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Behaviours that mutation testing found nothing to hold in place. */
class SurvivorBehaviourTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> TWO = List.of("lounge", "bed1");

    private List<String> ramps() {
        return sonos.sent.stream().filter(line -> line.startsWith("POST") && line.endsWith("/ramp")).toList();
    }

    @Test
    void aSleepOverOtherMusicThatIsAlreadyPlayingFadesWhatIsThere() {
        sonos.playing("jazz_fm", 30, "lounge");

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(applied("play")).isEmpty();
        assertThat(ramps()).hasSize(1);
    }

    @Test
    void aSleepWhoseRoomPlaysInAGroupWithOthersStartsItsOwn() {
        sonos.playing("radio_one", 30, "lounge", "study");

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(applied("play")).containsExactly("play lounge [lounge]");
    }

    @Test
    void aSleepWithNoRoomOnlineSaysSoAndFadesNothingWhenOneComesBack() {
        sonos.room("lounge").online = false;

        startSleep(sleep(ONE, List.of()));
        seconds(10);
        sonos.room("lounge").online = true;
        minutes(2);

        assertThat(news).contains("failed no room is online");
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aPlayThatStartsNothingIsSaidToHaveFailedAfterTwentySecondsAndNothingIsFaded() {
        sonos.eventLag = Duration.ofHours(1);

        startSleep(sleep(ONE, List.of()));
        seconds(15);
        assertThat(news).doesNotContain("failed it did not start playing");
        seconds(15);

        assertThat(news).contains("failed it did not start playing");
        minutes(2);
        assertThat(ramps()).isEmpty();
    }

    @Test
    void soundWithNoNameBeforeTheFirstFadeIsNotFadedWhereFavouritesAreNamed() {
        sonos.after = line -> {
            if (line.contains("/favourites/")) {
                sonos.room("lounge").favourite = null;
            }
        };
        sonos.eventLag = Duration.ZERO;

        startSleep(sleep(ONE, List.of()));
        seconds(15);

        assertThat(ramps()).isEmpty();
    }

    @Test
    void aSleepDoesNotFadeARoomThatHasDroppedOut() {
        sonos.after = line -> {
            if (line.contains("/favourites/")) {
                sonos.room("lounge").online = false;
            }
        };
        sonos.eventLag = Duration.ZERO;

        startSleep(sleep(ONE, List.of()));
        seconds(15);

        assertThat(ramps()).isEmpty();
    }

    @Test
    void wakeRoomsThatAllDropOutForAWhileAreNotTakenForARegrouping() {
        startWake(wake(TWO, List.of(), 10, 40, 20));
        minutes(2);
        sonos.room("lounge").online = false;
        sonos.room("bed1").online = false;
        minutes(2);

        assertThat(alerts).doesNotContain("Wake-up left alone");
    }

    @Test
    void wakeMusicThatCanNoLongerBeNamedIsNotTakenForSilence() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);
        sonos.favouritesFrom = Instant.MAX;
        minutes(3);

        assertThat(alerts).isEmpty();
    }

    @Test
    void aWakeFadeThatIsGoneWhileTheMusicIsSilentIsNotPostedAgain() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);
        int posted = ramps().size();
        sonos.room("lounge").playback = "PAUSED";
        sonos.forget(LOUNGE);
        seconds(20);

        assertThat(ramps()).hasSize(posted);
    }

    @Test
    void aWakeStoppedWhileItsPlayIsStillOutIsNotSaidToBeTryingStill() {
        sonos.slow("/favourites/radio_one", 200);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(20);

        engine.stopWake(ALARM);
        minutes(2);

        assertThat(alerts).doesNotContain("Wake-up still trying");
    }

    @Test
    void aPlayThatIsSlowToShowIsNotSentAgain() {
        sonos.eventLag = Duration.ofSeconds(18);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void whatCouldNotBeStoppedIsNamedAsTheMusic() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 10_000);

        engine.stopSleep(USER);
        minutes(40);

        assertThat(bodies).anyMatch(body -> body.contains("the music"))
            .noneMatch(body -> body.contains("the lights"));
    }
}
