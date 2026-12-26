package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import org.gregochr.liminal.homecontrol.ResourceState;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** When a fade is posted, and as what. */
class FadePostTest extends FadeBench {

    @Test
    void whatSomebodyEndedWhileNobodyLookedIsNotPostedAgain() {
        keep(30, "command-0");
        reads.lookup = ended("cancelled", "overridden", null);

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.TAKEN);
        assertThat(posted).isEmpty();
    }

    @Test
    void whatCannotBeAskedAboutIsLeftPending() {
        keep(30, "command-0");
        reads.lookup = new CommandLookup.Unavailable();

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(posted).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false, RUNNING", "true, SUCCEEDED"})
    void aFadeTheServiceFinishedIsPostedAgainForMusicAndNotForALight(boolean light, Fade.Status expected) {
        keep(30, "command-0");
        reads.lookup = ended("succeeded", null, null);

        assertThat(fade(light, request(null, null)).tick(() -> true)).isEqualTo(expected);
        assertThat(posted).hasSize(light ? 0 : 1);
    }

    @ParameterizedTest
    @CsvSource({"true, 30, RUNNING", "true, 33, TAKEN", "true, 32, RUNNING", "false, 60, RUNNING"})
    void aLightThatHasMovedFromWhereItsFadeWasLastSeenIsSomebodys(boolean light, int now, Fade.Status expected) {
        reads.put(LOUNGE, at(lamp(true, now)));
        keep(30, "command-0");
        reads.lookup = ended("failed", null, null);

        assertThat(fade(light, request(null, null)).tick(() -> true)).isEqualTo(expected);
    }

    @Test
    void aLightWithNoFadeOfOursBehindItHasNotBeenMoved() {
        reads.put(LOUNGE, at(lamp(true, 90)));
        session.note(TARGET, note -> note.level(30));

        assertThat(fade(true, request(null, null)).tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
    }

    @Test
    void aFadePostedSoonAfterItsStartIsAsAsked() {
        seconds(10);

        fade().tick(() -> true);

        assertThat(posted).containsExactly(request(null, null));
    }

    @Test
    void aFadePostedLateRunsOnlyForTheTimeThatIsLeft() {
        seconds(150);

        fade(false, request(null, 200)).tick(() -> true);

        assertThat(posted).singleElement().satisfies(ramp -> {
            assertThat(ramp.durationMs()).isEqualTo(450_000);
            assertThat(ramp.startAt()).isNull();
            // A quarter of the way from 200 to 500.
            assertThat(ramp.mirekFrom()).isEqualTo(275);
            assertThat(ramp.mirekTo()).isEqualTo(500);
        });
    }

    @Test
    void aFadeWithAStartingLevelPostedLateRunsFromWhenItShouldHaveStarted() {
        seconds(150);

        fade(false, request(BigDecimal.TEN, null)).tick(() -> true);

        assertThat(posted).singleElement().satisfies(ramp -> {
            assertThat(ramp.startAt()).isEqualTo(NOW);
            assertThat(ramp.durationMs()).isEqualTo(600_000);
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {600, 601})
    void aFadeWithNoTimeLeftIsNotPosted(long late) {
        seconds(late);

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(posted).isEmpty();
    }

    @Test
    void aFadeKeptFromBeforeIsPostedAsItWasKept() {
        RampRequest kept = new RampRequest(SLEEP_KEY, "logarithmic", BigDecimal.TEN, BigDecimal.ZERO, null, null,
            400_000, NOW.minusSeconds(100), true);
        session.note(TARGET, note -> note.posted(kept, null, null));
        seconds(150);

        fade().tick(() -> true);

        assertThat(posted).containsExactly(kept);
    }

    @Test
    void aFadeKeptWithAStartAndNoLevelCannotBePostedSoItIsWorkedOutAgain() {
        session.note(TARGET, note -> note.posted(new RampRequest(SLEEP_KEY, "logarithmic", null, BigDecimal.ZERO,
            null, null, 400_000, NOW.minusSeconds(100), true), null, null));

        fade().tick(() -> true);

        assertThat(posted).containsExactly(request(null, null));
    }

    @Test
    void aBrokenFadeLeavesTheLevelsReadThen() {
        assertThat(gone(ended("failed", null, null)).tick(() -> true)).isEqualTo(Fade.Status.PENDING);

        assertThat(observed).containsExactly("4");
    }

    @ParameterizedTest
    @CsvSource({"false, RUNNING", "true, TAKEN"})
    void aChangeFromOutsideSinceTheLastLookIsAPersonsOnlyAtALight(boolean light, Fade.Status expected) {
        keep(30, "command-0");
        reads.lookup = ended("cancelled", "external-change", null);

        assertThat(fade(light, request(null, null)).tick(() -> true)).isEqualTo(expected);
    }

    @Test
    void whatIsKeptOfALatePostSaysWhenItStarted() {
        seconds(150);

        fade(false, request(BigDecimal.TEN, null)).tick(() -> true);

        assertThat(session.note(TARGET).ramp().startAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @CsvSource({"10, 600000", "11, 589000"})
    void aFadeNoMoreThanTenSecondsLateIsAsAsked(long late, long duration) {
        seconds(late);

        fade().tick(() -> true);

        assertThat(posted).singleElement().extracting(RampRequest::durationMs).isEqualTo(duration);
    }

    private static ResourceState untimed() {
        return new ResourceState(room("PLAYING", "radio_one", 20, List.of("lounge")), null,
            member(SLEEP_KEY, NOW, 0, 0));
    }

    @Test
    void aRunningFadeWhoseLengthCannotBeReadIsNotKeptOverTheOnePosted() {
        Fade fade = fade();
        fade.tick(() -> true);
        followed.put(LOUNGE, untimed());

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(session.note(TARGET).ramp().durationMs()).isEqualTo(600_000);
    }

    @Test
    void aFadeLostAfterItsLengthCouldNotBeReadIsPostedAgainWithALength() {
        Fade fade = fade();
        fade.tick(() -> true);
        followed.put(LOUNGE, untimed());
        fade.tick(() -> true);
        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        epoch = "epoch-2";
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        posted.clear();

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(posted).singleElement().extracting(RampRequest::durationMs).isEqualTo(600_000L);
    }

    @Test
    void whatThisFadeLastSawIsPostedAgainOverAnythingNotedSince() {
        Fade fade = running();
        RampRequest elsewhere = new RampRequest("other-1", "linear", BigDecimal.TEN, BigDecimal.ONE, null, null, 1_000,
            NOW.plusSeconds(1), false);
        session.note(TARGET, note -> note.carrying(elsewhere));
        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        epoch = "epoch-2";
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        posted.clear();

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(posted).singleElement().extracting(RampRequest::rampKey).isEqualTo(SLEEP_KEY);
    }

    @Test
    void aRunningFadeIsKeptAsItIsSeen() {
        Fade fade = fade();
        fade.tick(() -> true);
        followed.put(LOUNGE, new ResourceState(room("PLAYING", "radio_one", 20, List.of("lounge")), null,
            member(SLEEP_KEY, NOW, 500_000, 0)));

        fade.tick(() -> true);

        assertThat(session.note(TARGET).ramp().durationMs()).isEqualTo(500_000);
    }
}
