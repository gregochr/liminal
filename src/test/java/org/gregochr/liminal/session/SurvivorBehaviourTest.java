package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Behaviours that mutation testing found nothing to hold in place. */
class SurvivorBehaviourTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> TWO = List.of("lounge", "bed1");

    private List<String> ramps() {
        return sonos.sent.stream().filter(line -> line.startsWith("POST") && line.endsWith("/ramp")).toList();
    }

    /** Whether the sleep's music is at its read of whether to post a fade. */
    private static boolean choosing() {
        return Thread.getAllStackTraces().entrySet().stream()
            .filter(thread -> thread.getKey().getName().endsWith(" music"))
            .anyMatch(thread -> Arrays.stream(thread.getValue())
                .anyMatch(frame -> "chosen".equals(frame.getMethodName())));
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
    void aPlayThatLeavesOneRoomOutIsGivenTwentySecondsNotTheMinuteOfOneStillComing() {
        sonos.eventLag = Duration.ZERO;
        sonos.after = line -> {
            if (line.contains("/favourites/")) {
                sonos.group("lounge", "study");
            }
        };

        startSleep(sleep(TWO, List.of()));
        seconds(30);

        assertThat(news).contains("failed it did not start playing");
    }

    @Test
    void soundWithNoNameBeforeTheFirstFadeIsNotFadedWhereFavouritesAreNamed() {
        // The name goes as the sleep looks at whether to post its first fade, after it has seen the play take.
        sonos.before = line -> {
            if (line.startsWith("GET /v1/state") && choosing()) {
                sonos.room("lounge").favourite = null;
            }
        };

        startSleep(sleep(ONE, List.of()));
        seconds(15);

        assertThat(applied("play")).hasSize(1);
        assertThat(ramps()).isEmpty();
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
        sonos.endRamp(LOUNGE, "failed", null);
        seconds(20);

        assertThat(ramps()).hasSize(posted);
    }

    @Test
    void aPlayThatIsSlowToShowIsNotSentAgain() {
        sonos.eventLag = Duration.ofSeconds(18);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);

        assertThat(applied("play")).hasSize(1);
    }
}
