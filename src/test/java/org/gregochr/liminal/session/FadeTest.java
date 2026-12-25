package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** One fade, a step at a time. */
class FadeTest extends Bench {

    private static final String TARGET = "sonos:lounge";

    private final Reads reads = new Reads();

    private final List<RampRequest> posted = new ArrayList<>();

    private final List<String> observed = new ArrayList<>();

    private CommandResult answer = new CommandResult.Done("command-1");

    private String epoch = "epoch-1";

    private final Map<String, ResourceState> followed = new java.util.LinkedHashMap<>();

    private Session session;

    @BeforeEach
    void aSession() {
        session = sleeper();
        reads.put(LOUNGE, at(room("PLAYING", "radio_one", 30, List.of("lounge"))));
        followed.put(LOUNGE, reads.resources.get(LOUNGE));
    }

    private RampRequest request(BigDecimal from, Integer mirek) {
        return new RampRequest(SLEEP_KEY, "logarithmic", from, BigDecimal.ZERO, mirek,
            mirek == null ? null : 500, 600_000, null, true);
    }

    private Fade fade(boolean light, RampRequest request) {
        Fade.Target target = new Fade.Target("the music", TARGET, reads,
            () -> new FollowedState(epoch, followed), LOUNGE, ramp -> {
                posted.add(ramp);
                return answer;
            }, light, latest -> observed.add(latest.apply(LOUNGE)
                .map(resource -> String.valueOf(resource.reported().volume())).orElse("none")));
        return new Fade(session, new Calls(session), target, request, NOW);
    }

    private Fade fade() {
        return fade(false, request(null, null));
    }

    private static ResourceState running(int volume, int failures) {
        return new ResourceState(room("PLAYING", "radio_one", volume, List.of("lounge")), null,
            member(SLEEP_KEY, NOW, 600_000, failures));
    }

    /** Posted, and then seen running. */
    private Fade running() {
        Fade fade = fade();
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        followed.put(LOUNGE, running(20, 0));
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        return fade;
    }

    @Test
    void whatIsSeenOfARunningFadeIsKept() {
        Fade fade = running();

        assertThat(fade.installed()).isTrue();
        assertThat(fade.unseen()).isFalse();
        assertThat(fade.target().name()).isEqualTo(TARGET);
        assertThat(fade.member().commandId()).isEqualTo("command-1");
        assertThat(fade.reported().volume()).isEqualTo(20);
        assertThat(session.note(TARGET).commandId()).isEqualTo("command-1");
        assertThat(observed).containsExactly("20");
    }

    @Test
    void aFadeIsUnseenUntilItHasBeenSeen() {
        Fade fade = fade();
        assertThat(fade.unseen()).isTrue();
        assertThat(fade.installed()).isFalse();

        fade.tick(() -> true);

        // Accepted, but no state has shown it yet.
        assertThat(fade.installed()).isTrue();
        assertThat(fade.unseen()).isTrue();
    }

    @Test
    void whatWasPostedIsKeptAtOnceWithTheTimeItStarted() {
        seconds(3);

        fade().tick(() -> true);

        assertThat(session.note(TARGET).commandId()).isEqualTo("command-1");
        assertThat(session.note(TARGET).ramp().startAt()).isEqualTo(NOW.plusSeconds(3));
    }

    @Test
    void aRefusedPostIsPendingAndKeepsNothing() {
        answer = new CommandResult.Refused("invalid-request", null);

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.PENDING);

        assertThat(session.note(TARGET)).isEqualTo(Note.NONE);
    }

    @Test
    void aFadeThatMayNotBePostedIsPendingAndASecondTryWaits() {
        Fade fade = fade();

        assertThat(fade.tick(() -> false)).isEqualTo(Fade.Status.PENDING);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(posted).isEmpty();
        seconds(15);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
    }

    @Test
    void aServiceThatCannotBeReadIsNotPostedTo() {
        reads.down = true;

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(posted).isEmpty();
    }

    @Test
    void aRampAlreadyRunningIsFollowedAndNotPostedAgain() {
        reads.put(LOUNGE, running(20, 0));

        Fade fade = fade();
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);

        assertThat(posted).isEmpty();
        assertThat(fade.unseen()).isFalse();
        assertThat(session.note(TARGET).ramp().startAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @ValueSource(longs = {59, 60})
    void thatItCannotBePostedIsToldOnceItHasBeenThatLong(long waited) {
        Fade fade = fade();
        fade.tellIfUnposted(Duration.ofSeconds(60), "x");
        fade.tick(() -> false);
        seconds(waited);

        fade.tellIfUnposted(Duration.ofSeconds(60), "x");
        fade.tellIfUnposted(Duration.ofSeconds(60), "x");
        sim.runNow();

        assertThat(alerts).hasSize(waited == 60 ? 1 : 0);
    }

    @Test
    void aFadeOnceUpIsNeverToldAsNotStarted() {
        Fade fade = fade();
        fade.tick(() -> false);
        seconds(15);
        fade.tick(() -> true);
        seconds(120);

        fade.tellIfUnposted(Duration.ofSeconds(60), "x");
        sim.runNow();

        assertThat(alerts).isEmpty();
    }

    @Test
    void anotherRunOfTheServiceHasLostTheRampSoItIsPostedAgainAtOnce() {
        Fade fade = running();
        epoch = "epoch-2";
        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(fade.installed()).isFalse();
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(posted).hasSize(2);
    }

    @Test
    void theRunTheFirstLookComesFromIsTheOneAFadeBelongsTo() {
        epoch = null;
        Fade fade = fade();
        fade.tick(() -> true);
        epoch = "epoch-2";

        // No run was known when it was posted: this one is taken for it.
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(fade.installed()).isTrue();
    }

    private Fade gone(CommandLookup lookup) {
        Fade fade = running();
        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        reads.put(LOUNGE, at(room("PLAYING", "radio_one", 4, List.of("lounge"))));
        reads.lookup = lookup;
        observed.clear();
        return fade;
    }

    @Test
    void aFadeThatRanOutLeavesTheLevelsReadThen() {
        assertThat(gone(ended("succeeded", null, null)).tick(() -> true)).isEqualTo(Fade.Status.SUCCEEDED);

        assertThat(observed).containsExactly("4");
    }

    @Test
    void aFadeTakenOverLeavesTheLevelsAlone() {
        assertThat(gone(ended("cancelled", "overridden", null)).tick(() -> true)).isEqualTo(Fade.Status.TAKEN);

        assertThat(observed).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false, BROKEN", "true, TAKEN"})
    void aChangeFromOutsideIsAPersonsOnlyAtALight(boolean light, Fade.Status expected) {
        Fade fade = fade(light, request(null, null));
        fade.tick(() -> true);
        reads.lookup = ended("cancelled", "external-change", null);

        Fade.Status status = fade.tick(() -> true);

        // A fade broken for the first time is pending, to be posted once more.
        assertThat(status).isEqualTo(expected == Fade.Status.BROKEN ? Fade.Status.PENDING : expected);
    }

    @Test
    void aPauseNamesWhoPaused() {
        Fade fade = gone(ended("cancelled", "paused", "command-9"));

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PAUSED);
        assertThat(fade.pausedBy()).isEqualTo("command-9");
    }

    @Test
    void aFailedFadeIsPostedOnceMoreAfterAShortWaitAndThenGivenUp() {
        Fade fade = gone(ended("failed", null, null));
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        seconds(14);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
        assertThat(posted).hasSize(1);
        seconds(1);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.BROKEN);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.BROKEN);
        assertThat(fade.unseen()).isTrue();
    }

    @Test
    void aCommandThatIsStillRunningIsWaitedFor() {
        Fade fade = gone(new CommandLookup.Unavailable());

        seconds(120);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        seconds(120);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
    }

    @Test
    void aForgottenCommandIsGivenNinetySecondsFromWhenItWasFirstNotKnown() {
        Fade fade = gone(new CommandLookup.NotFound());
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        seconds(89);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        seconds(1);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.PENDING);
    }

    @Test
    void anAnswerInBetweenStartsTheNinetySecondsAgain() {
        Fade fade = gone(new CommandLookup.NotFound());
        fade.tick(() -> true);
        seconds(60);
        reads.lookup = new CommandLookup.Unavailable();
        fade.tick(() -> true);
        reads.lookup = new CommandLookup.NotFound();
        fade.tick(() -> true);
        seconds(60);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
    }

    @Test
    void theServiceIsReadOnlyEveryThirtySecondsToSeeThatItIsThere() {
        Fade fade = running();
        fade.unheard();
        int read = reads.states;
        seconds(29);
        assertThat(fade.unheard()).isEqualTo(Duration.ofSeconds(29));
        assertThat(reads.states).isEqualTo(read);
        seconds(1);

        assertThat(fade.unheard()).isZero();
        assertThat(reads.states).isEqualTo(read + 1);
    }

    @Test
    void pastItsEndAFadeIsReadFromTheServiceRatherThanTheFollower() {
        Fade fade = running();
        reads.put(LOUNGE, running(7, 0));
        seconds(601);
        observed.clear();

        fade.tick(() -> true);

        assertThat(fade.reported().volume()).isEqualTo(7);
        assertThat(observed).containsExactly("7");
    }

    @Test
    void beforeItsEndAFadeIsReadFromTheFollower() {
        Fade fade = running();
        reads.put(LOUNGE, running(7, 0));
        seconds(600);

        fade.tick(() -> true);

        assertThat(fade.reported().volume()).isEqualTo(20);
    }

    @Test
    void aFadeThatStrugglesIsToldOfAndSoIsItsRecovery() {
        Fade fade = running();
        followed.put(LOUNGE, running(20, 4));
        fade.tick(() -> true);
        sim.runNow();
        assertThat(alerts).isEmpty();
        followed.put(LOUNGE, running(20, 5));
        fade.tick(() -> true);
        fade.tick(() -> true);
        followed.put(LOUNGE, running(20, 1));
        fade.tick(() -> true);
        followed.put(LOUNGE, running(20, 0));
        fade.tick(() -> true);
        fade.tick(() -> true);
        sim.runNow();

        assertThat(alerts).containsExactly("Fade struggling", "Fade recovered");
    }

    private void keep(int level, String command) {
        session.note(TARGET, note -> note.level(level).posted(null, command, "epoch-1"));
    }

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
}
