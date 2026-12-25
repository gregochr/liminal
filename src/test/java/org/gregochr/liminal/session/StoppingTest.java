package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** One thread's work on one room or light that is to be quietened, and what it says of it. */
class StoppingTest extends Bench {

    private static final String ROOM = "sonos:lounge";

    private static final String LAMP = "hue:" + LAMPS;

    private final List<StopOutcome> heard = new ArrayList<>();

    private Session session(List<String> rooms) {
        Session session = session(SessionId.sleep(USER, NOW), sleep(rooms, List.of(LAMPS)));
        rooms.forEach(room -> session.change(now -> now.playing(room)));
        return session;
    }

    private Session sounding() {
        sonos.playing("radio_one", 20, "lounge");
        return session(List.of("lounge"));
    }

    private void stop(Session session, String name, Stopping.Mode mode, Session newer) {
        session.pressed(sim.clock.instant(), false);
        session.stop(Map.of(name, new Stops.Reason(mode, newer)));
        new Stopping(session).work(name, heard::add);
        sim.runNow();
    }

    private void stop(Session session, Stopping.Mode mode) {
        stop(session, ROOM, mode, null);
    }

    private String landed(Session session) {
        return session.saved(SavedSession::getLanded);
    }

    @Test
    void aSoundingRoomIsPausedAndSaidToBeStoppingBeforeAndAfter() {
        Session session = sounding();

        stop(session, Stopping.Mode.LIVE);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(heard).containsExactly(StopOutcome.STOPPING, StopOutcome.STOPPING);
        assertThat(landed(session)).isEqualTo(ROOM);
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"radio_two, PLAYING, OTHER_MUSIC", "radio_one, PAUSED, QUIET"})
    void aRoomThatPlaysOtherMusicOrNothingIsLeft(String favourite, String playback, StopOutcome expected) {
        Session session = sounding();
        sonos.room("lounge").favourite = favourite;
        sonos.room("lounge").playback = playback;

        stop(session, Stopping.Mode.LIVE);
        seconds(10);

        assertThat(sonos.sent).isEmpty();
        assertThat(heard).containsExactly(expected);
        assertThat(landed(session)).isEqualTo(ROOM);
    }

    @Test
    void aRoomRegroupedWithSomebodyElsesIsLeft() {
        Session session = sounding();
        sonos.group("lounge", "study");

        stop(session, Stopping.Mode.LIVE);
        seconds(10);

        assertThat(heard).containsExactly(StopOutcome.REGROUPED);
        assertThat(sonos.sent).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = Stopping.Mode.class, names = {"LIVE", "LATE"})
    void aRoomAboutToPlayIsPausedOnlyByAStopOfARunningSession(Stopping.Mode mode) {
        Session session = sounding();
        sonos.room("lounge").playback = "TRANSITIONING";

        stop(session, mode);

        assertThat(applied("pause")).hasSize(mode == Stopping.Mode.LIVE ? 1 : 0);
    }

    @Test
    void aRoomTheSessionNoLongerHasIsSentNothing() {
        Session session = sounding();
        session.change(now -> now.take(List.of("lounge"), List.of()));

        stop(session, Stopping.Mode.LIVE);
        seconds(5);

        assertThat(sonos.sent).isEmpty();
        assertThat(heard).containsExactly(StopOutcome.STOPPING);
    }

    @Test
    void aSessionSilencedSendsNothingAndKeepsNothing() {
        Session session = sounding();
        session.quiet().stop();

        stop(session, Stopping.Mode.LIVE);
        seconds(5);

        assertThat(sonos.sent).isEmpty();
        assertThat(landed(session)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"59, 0", "60, 1"})
    void aRoomThatCannotBePausedIsGivenUpAfterSixtySeconds(long waited, int told) {
        Session session = sounding();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1_000);
        session.keep(SavedSession::getLeftOver, SavedSession::setLeftOver, ROOM + "=x", true);

        stop(session, Stopping.Mode.LIVE);
        seconds(waited);
        sim.runNow();

        assertThat(alerts).hasSize(told);
        assertThat(heard.stream().filter(StopOutcome.COULD_NOT_STOP::equals)).hasSize(told);
        assertThat(landed(session)).isEmpty();
        assertThat(session.saved(SavedSession::getLeftOver)).isEqualTo(ROOM + "=x");
    }

    @Test
    void aRoomLeftOverIsForgottenHoweverItEndsButIsNotSaidToHaveLanded() {
        Session session = sounding();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1_000);
        session.keep(SavedSession::getLeftOver, SavedSession::setLeftOver, ROOM + "=x", true);
        session.keep(SavedSession::getLeftOver, SavedSession::setLeftOver, "sonos:bed1=x", true);

        stop(session, ROOM, Stopping.Mode.LEFTOVER, null);
        minutes(2);

        assertThat(session.saved(SavedSession::getLeftOver)).isEqualTo("sonos:bed1=x");
        assertThat(landed(session)).isEmpty();
    }

    @Test
    void aLeftOverRoomAPersonHasPausedAndPlayedSinceARefusedPauseIsLeftPlaying() {
        Session session = sounding();
        sonos.fail("/pause", FakeApi.Fault.STALE, 1);
        // Nobody pressed stop, so only the refused pause says from when a person's wish counts.
        session.stop(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LEFTOVER, null)));
        new Stopping(session).work(ROOM, heard::add);
        sim.runNow();
        seconds(1);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        sonos.playing("radio_one", 20, "lounge");

        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(heard).endsWith(StopOutcome.OTHER_MUSIC);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRoomLeftOverWaitsForAsLongAsTheNewerMusicIsStarting(boolean starting) {
        Session session = sounding();
        sonos.group("lounge", "study");
        Session newer = waker(wake(List.of("study"), List.of(), 10, 40, 20));
        if (!starting) {
            newer.remember(record -> record.setMusicStartedAt(NOW));
        }

        stop(session, ROOM, Stopping.Mode.LEFTOVER, newer);
        minutes(3);

        assertThat(alerts).hasSize(starting ? 0 : 1);
        // No engine knows this session: nothing else would end its wait.
        session.quiet().stop();
    }

    @ParameterizedTest
    @CsvSource({"settled", "ended", "halted", "gone"})
    void aNewerSessionThatHasGivenUpItsMusicIsNotWaitedFor(String how) {
        Session session = sounding();
        sonos.group("lounge", "study");
        Session newer = waker(wake(List.of("study"), List.of(), 10, 40, 20));
        switch (how) {
            case "settled" -> newer.settle("music");
            case "ended" -> newer.change(now -> now.over(NOW));
            case "halted" -> newer.halt().stop();
            default -> newer = null;
        }

        stop(session, ROOM, Stopping.Mode.LEFTOVER, newer);
        seconds(61);

        assertThat(alerts).containsExactly("Could not stop");
    }

    @Test
    void anOfflineRoomThatWasNeverSentAPlayIsQuiet() {
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));
        sonos.room("lounge").online = false;

        stop(session, Stopping.Mode.LIVE);

        assertThat(heard).containsExactly(StopOutcome.QUIET);
    }

    @Test
    void aRoomWithAPlayStillToRunIsNotTakenForQuiet() {
        Session session = sounding();
        sonos.room("lounge").playback = "STOPPED";
        sonos.slow("/favourites/radio_one", 30);
        ports.sonos().playFavourite("lounge", "radio_one", null, null);

        stop(session, Stopping.Mode.LIVE);
        seconds(5);

        assertThat(heard).isEmpty();
    }

    @Test
    void aRoomStillFadedByUsIsSoundingThoughItNamesNothing() {
        Session session = sounding();
        sonos.room("lounge").favourite = null;
        ports.sonos().startRamp("lounge", new org.gregochr.liminal.homecontrol.RampRequest(SLEEP_KEY, "linear",
            null, BigDecimal.ZERO, null, null, 600_000, null, true));
        seconds(2);

        stop(session, Stopping.Mode.LATE);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = Stopping.Mode.class, names = {"LIVE", "LATE"})
    void aRoomThatCannotBeReadIsPausedByAStopOfARunningSessionOnly(Stopping.Mode mode) {
        Session session = sounding();
        sonos.listed = false;

        stop(session, mode);

        assertThat(applied("pause")).hasSize(mode == Stopping.Mode.LIVE ? 1 : 0);
    }

    // Lights

    private final HueGroup group = HueGroup.parse(LAMPS);

    private void darken(Session session) {
        stop(session, LAMP, Stopping.Mode.LIVE, null);
    }

    @ParameterizedTest
    @CsvSource({"59, 0", "60, 1"})
    void aLightThatCannotBeTurnedOffIsGivenUpAfterSixtySeconds(long waited, int told) {
        Session session = session(List.of("lounge"));
        hue.fail("/off", FakeApi.Fault.OFFLINE, 1_000);

        darken(session);
        seconds(waited);
        sim.runNow();

        assertThat(alerts).hasSize(told);
        assertThat(landed(session)).isEqualTo("");
    }

    @Test
    void aLightTurnedOffHasLanded() {
        Session session = session(List.of("lounge"));

        darken(session);
        seconds(10);

        assertThat(hue.done).containsExactly("off " + LAMPS);
        assertThat(landed(session)).isEqualTo(LAMP);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aLightNoLongerTheSessionsIsNotTurnedOff() {
        Session session = session(List.of("lounge"));
        session.change(now -> now.take(List.of(), List.of(LAMPS)));

        darken(session);
        seconds(5);

        assertThat(hue.sent).isEmpty();
    }

    @Test
    void aWakesLightsOnlyLoseTheirFade() {
        Session session = waker(wake(List.of("lounge"), List.of(LAMPS), 10, 40, 20));
        ports.hue().startRamp(group, new org.gregochr.liminal.homecontrol.RampRequest(WAKE_KEY, "wake",
            BigDecimal.TEN, BigDecimal.valueOf(40), null, null, 600_000, null, false));
        hue.sent.clear();

        darken(session);
        seconds(10);

        assertThat(hue.sent).containsExactly("DELETE /v1/rooms/lamps/ramp");
        assertThat(hue.groups.get(LAMPS).on).isTrue();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void anOffThatLandsIsNotDoneUntilNothingIsOnItsWayToTheLight() {
        Session session = session(List.of("lounge"));
        hue.slow("/light", 20);
        ports.hue().setLight(group, new org.gregochr.liminal.homecontrol.LightRequest(true, BigDecimal.TEN, null,
            null));

        darken(session);
        seconds(5);
        assertThat(landed(session)).isEmpty();
        seconds(60);

        assertThat(landed(session)).isEqualTo(LAMP);
    }

    @Test
    void aSleepsOffRefusedAsStaleIsTriedUnlessSomebodyHasSinceTurnedTheLightUp() {
        Session session = session(List.of("lounge"));
        session.unapplied().put(LAMP, 40);
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(60);
        session.stop(Map.of(LAMP, new Stops.Reason(Stopping.Mode.LIVE, null)));
        new Stopping(session).work(LAMP, heard::add);
        sim.runNow();

        assertThat(hue.sent).isEmpty();
    }

    @Test
    void aLightIsLitAgainOnlyByAPersonSoAnUnrefusedOffIsAlwaysSent() {
        Session session = session(List.of("lounge"));
        session.unapplied().put(LAMP, 60);
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(50);
        session.stop(Map.of(LAMP, new Stops.Reason(Stopping.Mode.LIVE, null)));
        new Stopping(session).work(LAMP, heard::add);
        sim.runNow();

        assertThat(hue.done).containsExactly("off " + LAMPS);
    }

    @Test
    void aStopThatPausesARoomForgetsThatItWasLeftOver() {
        Session session = sounding();
        session.keep(SavedSession::getLeftOver, SavedSession::setLeftOver, ROOM + "=x", true);

        stop(session, Stopping.Mode.LIVE);
        seconds(10);

        assertThat(session.saved(SavedSession::getLeftOver)).isEmpty();
    }

    @Test
    void aLeftOverRoomThatIsPausedOnAStoppedSessionIsNotSaidToHaveLanded() {
        Session session = sounding();

        stop(session, ROOM, Stopping.Mode.LEFTOVER, null);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(landed(session)).isEmpty();
    }

    @Test
    void aQuietingOfASessionNobodyStoppedIsNotRecorded() {
        Session session = sounding();
        session.ask(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LIVE, null)));
        new Stopping(session).work(ROOM, heard::add);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(landed(session)).isNullOrEmpty();
    }

    @Test
    void aSilentRoomNeverSentAPlayIsQuietAtOnceEvenWithACommandStillToRun() {
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));
        sonos.slow("/favourites/radio_one", 30);
        sim.spawn("another", () -> ports.sonos().playFavourite("lounge", "radio_one", null, null));
        sim.runNow();

        stop(session, Stopping.Mode.LIVE);

        assertThat(heard).containsExactly(StopOutcome.QUIET);
    }

    @ParameterizedTest
    @CsvSource({"LIVE, true", "LATE, false"})
    void soundWithNoNameIsLeftWhereNamesAreListedOrTheSessionIsOver(Stopping.Mode mode, boolean listsNames) {
        Session session = sounding();
        sonos.room("lounge").favourite = null;
        if (!listsNames) {
            sonos.favouritesFrom = Instant.MAX;
        }

        stop(session, mode);
        seconds(10);

        assertThat(sonos.sent).isEmpty();
        session.quiet().stop();
    }

    @Test
    void anotherSessionsFadeOnARoomDoesNotMakeItsSoundOurs() {
        Session session = sounding();
        sonos.room("lounge").favourite = null;
        ports.sonos().startRamp("lounge", new org.gregochr.liminal.homecontrol.RampRequest(WAKE_KEY, "linear",
            null, BigDecimal.ZERO, null, null, 600_000, null, true));
        seconds(2);

        stop(session, Stopping.Mode.LATE);
        seconds(10);

        assertThat(applied("pause")).isEmpty();
        session.quiet().stop();
    }

    @Test
    void aPersonsEarlierPauseDoesNotSpareALeftOverRoomThatNobodyPressedStopFor() {
        Session session = sounding();
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(1);
        sonos.playing("radio_one", 20, "lounge");
        session.stop(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LEFTOVER, null)));
        new Stopping(session).work(ROOM, heard::add);
        seconds(10);

        assertThat(applied("pause")).contains("pause lounge");
        assertThat(heard).doesNotContain(StopOutcome.OTHER_MUSIC);
    }

    @Test
    void aPausedRoomWithACommandStillToRunIsNotSaidToHaveBeenQuietAlready() {
        sonos.playing("radio_one", 20, "lounge");
        // Never sent a play, so a command still to run there does not make its silence uncertain.
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));

        stop(session, Stopping.Mode.LIVE);
        sonos.slow("/volume", 30);
        sim.spawn("another", () -> ports.sonos().setVolume("lounge", 20));
        seconds(60);

        assertThat(heard).isNotEmpty().doesNotContain(StopOutcome.QUIET);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void anOffThatFailedIsSentAgainThoughTheLightHasSinceBeenTurnedUp() {
        Session session = session(List.of("lounge"));
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(30);
        hue.fail("/off", FakeApi.Fault.FAILS, 1);

        darken(session);
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(80);
        seconds(20);

        assertThat(hue.done).containsExactly("off " + LAMPS);
    }

    @Test
    void aDroppedSessionSendsNoStopOfItsOwn() {
        Session session = sounding();
        session.change(SessionState::drop);

        stop(session, Stopping.Mode.LIVE);
        seconds(5);

        assertThat(sonos.sent).isEmpty();
    }
}
