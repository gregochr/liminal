package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** A wake's goal, and the looking after of its music once it sounds. */
class WakeTest extends Bench {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private static final String ROOM = "sonos:lounge";

    private final AtomicReference<WakeKeep.Result> result = new AtomicReference<>();

    private Session session;

    private Instant began;

    private void sounding(int start, int target, int minutes) {
        session = waker(wake(BOTH, List.of(), start, target, minutes));
        sonos.playing("radio_one", start, "lounge", "bed1");
        began = sim.clock.instant();
        session.remember(record -> record.setMusicStartedAt(began));
    }

    private void keep(Duration length) {
        sim.spawn("keep", () -> result.set(new WakeKeep(session, new Calls(session)).until(began, began.plus(length))));
        sim.runNow();
    }

    private void keeping() {
        sounding(10, 40, 20);
        keep(Duration.ofMinutes(20));
    }

    private Instant soundedAt() {
        return session.saved(SavedSession::getSoundedAt);
    }

    @Test
    void musicThatKeepsSoundingIsFadedUpAndEndsAtItsTime() {
        keeping();
        seconds(1199);
        assertThat(result).hasValue(null);
        seconds(20);

        assertThat(result).hasValue(WakeKeep.Result.END);
        assertThat(applied("ramp ")).hasSize(1);
        assertThat(sonos.room("lounge").volume).isEqualTo(40);
        sim.run(Duration.ofMinutes(1));
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aWakeThatDoesNotRiseEndsAtItsTimeWithNoFade() {
        sounding(40, 40, 20);
        keep(Duration.ofMinutes(2));
        seconds(125);

        assertThat(result).hasValue(WakeKeep.Result.END);
        assertThat(applied("ramp ")).isEmpty();
    }

    @Test
    void aWakeWithNoRoomLeftIsLeft() {
        sounding(10, 40, 20);
        session.change(now -> now.take(BOTH, List.of()));

        keep(Duration.ofMinutes(20));

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aStoppedWakeIsLeftWithoutALook() {
        sounding(10, 40, 20);
        session.stop(Map.of());

        keep(Duration.ofMinutes(20));

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aWakeHaltedWhileItWaitsIsLeft() {
        keeping();

        session.halt().stop();
        sim.runNow();

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
    }

    @ParameterizedTest
    @CsvSource({"STOPPED, radio_one, LOST", "PLAYING, radio_two, LEFT", "PLAYING, , LEFT"})
    void whatHasChangedIsGivenThirtySecondsToChangeBack(String playback, String favourite, WakeKeep.Result expected) {
        keeping();
        seconds(20);
        sonos.cancel(LOUNGE, "restart");
        sonos.room("lounge").playback = playback;
        sonos.room("lounge").favourite = favourite;
        seconds(29);
        assertThat(result).hasValue(null);
        seconds(16);

        assertThat(result).hasValue(expected);
        assertThat(alerts.contains("Wake-up left alone")).isEqualTo(expected == WakeKeep.Result.LEFT
            && favourite == null);
    }

    @Test
    void soundWithNoNameIsNotJudgedWhileNoFavouritesAreListed() {
        keeping();
        seconds(20);
        sonos.favouritesFrom = Instant.MAX;
        minutes(3);

        assertThat(result).hasValue(null);
    }

    @Test
    void aPauseByHandLeavesTheWakeStopped() {
        keeping();
        seconds(20);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(60);

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
    }

    @Test
    void aVolumeSetByHandDuringTheFadeLeavesItThere() {
        keeping();
        seconds(20);
        sonos.other(LOUNGE, "volume", FakeApi.JSON.createObjectNode().put("volume", 3));
        seconds(30);

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
    }

    @Test
    void roomsRegroupedForThirtySecondsAreLeftAlone() {
        keeping();
        seconds(20);
        sonos.group("lounge", "study");
        seconds(29);
        assertThat(result).hasValue(null);
        seconds(16);

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
        assertThat(alerts).contains("Wake-up left alone");
    }

    @Test
    void whenItSoundedIsKeptNoMoreThanEveryTenSeconds() {
        keeping();
        Instant first = soundedAt();
        assertThat(first).isEqualTo(NOW);
        seconds(5);
        assertThat(soundedAt()).isEqualTo(first);
        seconds(5);

        assertThat(soundedAt()).isEqualTo(NOW.plusSeconds(10));
    }

    @Test
    void aLevelIsNotTakenForSomebodysUntilTheFadeHasSettled() {
        sounding(10, 40, 1);
        keep(Duration.ofMinutes(20));
        seconds(65);
        assertThat(session.note(ROOM).heard()).isNull();
        seconds(5);

        assertThat(session.note(ROOM).heard()).isEqualTo(40);
    }

    @Test
    void theFadeGoesOnInTheNextRoomWhenTheFirstGoesAway() {
        keeping();
        seconds(20);

        sonos.room("lounge").online = false;
        sonos.group("bed1");
        sonos.room("bed1").playback = "PLAYING";
        sonos.room("bed1").favourite = "radio_one";
        seconds(30);

        assertThat(applied("ramp ")).hasSize(2).last().asString().contains("bed1");
        assertThat(result).hasValue(null);
    }

    @Test
    void aSilenceCountsFromItsFirstLookAndEndsTheWakeAtThirtySecondsExactly() {
        keeping();
        seconds(20);
        sonos.cancel(LOUNGE, "restart");
        sonos.room("lounge").playback = "STOPPED";
        // First seen at 25.
        seconds(34);
        assertThat(result).hasValue(null);
        seconds(1);

        assertThat(result).hasValue(WakeKeep.Result.LOST);
    }

    @ParameterizedTest
    @CsvSource({"radio_two", ","})
    void whatElseSoundsInOneRoomIsNothingWhileOursSoundsInAnother(String favourite) {
        sounding(40, 40, 20);
        sonos.group("lounge");
        sonos.group("bed1");
        sonos.playing("radio_one", 40, "lounge");
        sonos.playing(favourite, 25, "bed1");
        keep(Duration.ofMinutes(20));
        minutes(2);

        assertThat(result).hasValue(null);
        assertThat(session.note(ROOM).heard()).isEqualTo(40);
        assertThat(session.note("sonos:bed1").heard()).isNull();
    }

    @Test
    void withNoFadeALevelIsSomebodysTenSecondsIn() {
        sounding(40, 40, 20);
        keep(Duration.ofMinutes(20));
        seconds(1);
        assertThat(session.note(ROOM).heard()).isNull();
        seconds(20);

        assertThat(session.note(ROOM).heard()).isEqualTo(40);
    }

    @Test
    void whenItLastSoundedIsWhatWasSavedOfIt() {
        sounding(40, 40, 20);
        seconds(50);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(50);
        session.remember(record -> record.setSoundedAt(NOW.plusSeconds(90)));

        keep(Duration.ofMinutes(20));
        seconds(60);

        // The pause was before the music was last heard, so it does not explain the silence now.
        assertThat(result).hasValue(WakeKeep.Result.LOST);
    }

    @Test
    void aPauseWhoseCommandIsNamedEndsTheFadingWakeAtOnce() {
        keeping();
        seconds(20);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(16);

        assertThat(result).hasValue(WakeKeep.Result.LEFT);
    }

    @Test
    void aFadeThatOutlastsItsEndIsFollowedUntilItIsDone() {
        sounding(10, 40, 20);
        keep(Duration.ofMinutes(10));
        minutes(15);
        assertThat(result).hasValue(null);
        minutes(6);

        assertThat(result).hasValue(WakeKeep.Result.END);
        assertThat(applied("ramp ")).hasSize(1);
    }

    @Test
    void aFadeThatWasNeverPostedDoesNotKeepAWakePastItsEndNorIsPostedAfterIt() {
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 1_000);
        sounding(10, 40, 2);
        keep(Duration.ofMinutes(5));
        minutes(3);
        long sent = sonos.sent.size();
        minutes(2);
        seconds(20);

        assertThat(result).hasValue(WakeKeep.Result.END);
        assertThat(sonos.sent).hasSize((int) sent);
    }

    // The goal

    private final Map<String, ResourceState> rooms = new LinkedHashMap<>();

    private boolean met(boolean ownPlay, int level) {
        WakeGoal goal = new WakeGoal(ports.sonos(), wake(BOTH, List.of(), 10, 40, 20), "mine");
        return goal.met(new ServiceState(rooms), BOTH, BOTH, ownPlay, level);
    }

    private void both(String playback, String favourite, int volume, List<String> group) {
        rooms.put(LOUNGE, at(room(playback, favourite, volume, group)));
        rooms.put(BED, at(room(playback, favourite, volume, group)));
    }

    @Test
    void theGoalIsTheFavouriteLoudEnoughToTheRoomsChosen() {
        both("PLAYING", "radio_one", 10, BOTH);

        assertThat(met(false, 10)).isTrue();
        assertThat(met(false, 11)).isFalse();
        assertThat(met(true, 11)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOPPED", "PAUSED"})
    void silenceIsNotTheGoal(String playback) {
        both(playback, "radio_one", 10, BOTH);

        assertThat(met(true, 10)).isFalse();
    }

    @Test
    void otherMusicOrAnotherGroupIsNotTheGoal() {
        both("PLAYING", "radio_two", 10, BOTH);
        assertThat(met(true, 10)).isFalse();

        both("PLAYING", "radio_one", 10, List.of("lounge", "bed1", "study"));
        rooms.put("rooms/study", at(room("PLAYING", "radio_one", 10, List.of("lounge", "bed1", "study"))));
        assertThat(met(true, 10)).isFalse();

        both("PLAYING", "radio_one", 10, List.of("lounge"));
        assertThat(met(true, 10)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"mine, true", "another, false"})
    void anotherSessionsFadeIsNotTheGoal(String key, boolean met) {
        both("PLAYING", "radio_one", 10, BOTH);
        RampMember ramp = member(key, NOW, 1000, 0);
        rooms.put(LOUNGE, new ResourceState(rooms.get(LOUNGE).reported(), null, ramp));

        assertThat(met(true, 10)).isEqualTo(met);
    }

    @Test
    void aMutedRoomIsNotTheGoal() {
        both("PLAYING", "radio_one", 10, BOTH);
        Reported muted = new Reported(true, false, "PLAYING", BOTH, "lounge", "radio_one", 10, true, false, null,
            null, null);
        rooms.put(BED, at(muted));

        assertThat(met(true, 10)).isFalse();
    }

    @Test
    void theStartOfARampIsNotAFade() {
        RampRequest request = new RampRequest("mine", "wake", BigDecimal.TEN, BigDecimal.ONE, null, null, 1, null,
            false);

        assertThat(Note.NONE.carrying(request).ramp()).isEqualTo(request);
    }
}
