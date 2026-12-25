package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Every row of the outcome table, for sleep and for wake. */
class RampOutcomeTest extends EngineFixture {

    private void running(SessionKind kind) {
        if (kind == SessionKind.SLEEP) {
            startSleep(sleep());
        } else {
            startWake(wake());
        }
        minutes(1);
    }

    private static String leftAlone(SessionKind kind) {
        return kind == SessionKind.SLEEP ? "Fade ended early" : "Wake-up left alone";
    }

    private long rampPosts(FakeApi fake) {
        return fake.sent.stream().filter(line -> line.startsWith("POST") && line.endsWith("/ramp")).count();
    }

    @ParameterizedTest
    @CsvSource({"SLEEP,replaced", "SLEEP,overridden", "SLEEP,deleted", "SLEEP,all-off", "WAKE,replaced",
        "WAKE,overridden", "WAKE,deleted", "WAKE,all-off", "SLEEP,paused"})
    void aFadeSomebodyTookOverIsLeftAlone(SessionKind kind, String reason) {
        running(kind);
        List<String> music = List.copyOf(sonos.sent);
        List<String> lights = List.copyOf(hue.sent);

        sonos.cancel(LOUNGE, reason);
        hue.cancel(LAMPS, reason);
        minutes(60);

        assertThat(sonos.sent).isEqualTo(music);
        assertThat(hue.sent).isEqualTo(lights);
        assertThat(alerts).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aWakesMusicStoppedWithNobodyNamedIsStartedAgainOnce() {
        running(SessionKind.WAKE);
        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";

        sonos.cancel(LOUNGE, "paused");
        minutes(1);

        assertThat(alerts).containsExactly("Wake-up music restarted");
        assertThat(applied("play")).hasSize(2);
        assertThat(rampPosts(sonos)).isEqualTo(2);
    }

    @Test
    void aWakeAPersonPausedIsOver() {
        running(SessionKind.WAKE);
        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";

        sonos.cancelBy(LOUNGE, "paused", "deck-1");
        minutes(30);

        assertThat(alerts).isEmpty();
        assertThat(applied("play")).hasSize(1);
        assertThat(rampPosts(sonos)).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"SLEEP,cancelled,external-change", "SLEEP,cancelled,device-offline", "SLEEP,cancelled,resource-gone",
        "SLEEP,failed,", "SLEEP,superseded,", "SLEEP,cancelled,something-new", "WAKE,cancelled,external-change",
        "WAKE,failed,", "WAKE,abandoned,", "SLEEP,failed,replaced", "WAKE,failed,paused"})
    void anyOtherEndingIsPostedAgainOnceAsItStood(SessionKind kind, String status, String reason) {
        running(kind);
        FakeRamp first = sonos.ramps.get(LOUNGE);

        sonos.endRamp(LOUNGE, status, reason);
        minutes(1);

        FakeRamp again = sonos.ramps.get(LOUNGE);
        assertThat(rampPosts(sonos)).isEqualTo(2);
        assertThat(again.key).isEqualTo(first.key);
        assertThat(again.curve).isEqualTo(first.curve);
        assertThat(again.startAt).isEqualTo(first.startAt);
        assertThat(again.durationMs).isEqualTo(first.durationMs);
        assertThat(again.thenOff).isEqualTo(first.thenOff);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSecondEndingPausesASleepAtItsOriginalEnd() {
        running(SessionKind.SLEEP);
        sonos.endRamp(LOUNGE, "failed", null);
        hue.endRamp(LAMPS, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        hue.endRamp(LAMPS, "failed", null);

        minutes(27);
        assertThat(applied("pause")).isEmpty();
        assertThat(hue.done).noneMatch(line -> line.startsWith("off"));
        minutes(2);
        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
        minutes(10);

        assertThat(hue.done).filteredOn(line -> line.startsWith("off")).containsExactly("off rooms/lamps");
        assertThat(rampPosts(sonos)).isEqualTo(2);
        assertThat(alerts).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aSecondEndingSetsAWakesTargetAtItsOriginalEnd() {
        running(SessionKind.WAKE);
        sonos.endRamp(LOUNGE, "failed", null);
        hue.endRamp(LAMPS, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        hue.endRamp(LAMPS, "failed", null);

        minutes(17);
        assertThat(applied("volume")).isEmpty();
        minutes(2);

        assertThat(applied("volume")).containsExactly("volume lounge 40", "volume bed1 40");
        assertThat(hue.done).contains("light rooms/lamps 40");
        assertThat(alerts).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"SLEEP,/pause", "WAKE,/volume"})
    void aFallbackThatFailsIsPushed(SessionKind kind, String path) {
        running(kind);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        sonos.fail(path, FakeApi.Fault.OFFLINE, 10_000);

        minutes(65);

        assertThat(alerts).containsExactly("Fade did not finish");
    }

    @Test
    void aRepostThatCannotBeMadeEndsAtTheOriginalEnd() {
        running(SessionKind.SLEEP);
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 500);
        sonos.endRamp(LOUNGE, "failed", null);

        minutes(32);

        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void aRoomAddedMidFadeMeansNothingMoreIsSentToTheGroup(SessionKind kind) {
        running(kind);
        sonos.group("lounge", "bed1", "study");
        List<String> before = List.copyOf(sonos.sent);

        sonos.endRamp(LOUNGE, "cancelled", "external-change");
        minutes(60);

        assertThat(sonos.sent).isEqualTo(before);
        assertThat(alerts).containsExactly(leftAlone(kind));
    }

    @Test
    void aChosenRoomThatLeftTheGroupIsStillPausedAtTheEnd() {
        running(SessionKind.SLEEP);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.group("lounge");

        minutes(60);

        assertThat(applied("pause")).containsExactly("pause lounge", "pause bed1");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFailedLightFadeLeavesTheMusicAlone() {
        running(SessionKind.SLEEP);
        hue.endRamp(LAMPS, "failed", null);
        minutes(1);

        assertThat(rampPosts(hue)).isEqualTo(2);
        assertThat(rampPosts(sonos)).isEqualTo(1);
    }

    @Test
    void aFadeThatStrugglesIsPushedOnceUntilItRecovers() {
        running(SessionKind.WAKE);
        sonos.ramps.get(LOUNGE).failures = 4;
        seconds(10);
        assertThat(alerts).isEmpty();
        sonos.ramps.get(LOUNGE).failures = 5;
        seconds(20);
        sonos.ramps.get(LOUNGE).failures = 2;
        seconds(10);
        sonos.ramps.get(LOUNGE).failures = 6;
        seconds(10);
        assertThat(alerts).containsExactly("Fade struggling");
        assertThat(progress).last().satisfies(view -> assertThat(view.failures()).isEqualTo(6));

        sonos.ramps.get(LOUNGE).failures = 0;
        seconds(10);
        sonos.ramps.get(LOUNGE).failures = 5;
        seconds(10);

        assertThat(alerts).containsExactly("Fade struggling", "Fade recovered", "Fade struggling");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void afterARestartTheFadeIsPostedAgainAsItWasLastSeen(SessionKind kind) {
        running(kind);
        FakeRamp ramp = sonos.ramps.get(LOUNGE);
        ramp.from = BigDecimal.valueOf(22);
        ramp.startAt = ramp.startAt.plusSeconds(30);
        ramp.durationMs = 600_000;
        seconds(10);

        sonos.restart();
        sonos.listed = false;
        minutes(1);
        assertThat(rampPosts(sonos)).isEqualTo(1);
        sonos.listed = true;
        if (kind == SessionKind.SLEEP) {
            // A wake would carry on in the room that is left.
            sonos.room("lounge").online = false;
            minutes(1);
            assertThat(rampPosts(sonos)).isEqualTo(1);
            sonos.room("lounge").online = true;
        }
        minutes(1);

        FakeRamp again = sonos.ramps.get(LOUNGE);
        assertThat(rampPosts(sonos)).isEqualTo(2);
        assertThat(again.key).isEqualTo(ramp.key);
        assertThat(again.from).isEqualByComparingTo(BigDecimal.valueOf(22));
        assertThat(again.startAt).isEqualTo(ramp.startAt);
        assertThat(again.durationMs).isEqualTo(600_000);
    }

    @ParameterizedTest
    @CsvSource({"SLEEP,pause,32", "WAKE,volume,22"})
    void afterARestartPastTheEndTheEndIsDoneAtOnce(SessionKind kind, String action, int away) {
        running(kind);
        sonos.restart();
        sonos.listed = false;
        minutes(away);
        sonos.listed = true;
        minutes(1);

        assertThat(applied(action)).isNotEmpty();
        assertThat(rampPosts(sonos)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void afterARestartARegroupedRoomIsLeftAlone(SessionKind kind) {
        running(kind);
        List<String> before = List.copyOf(sonos.sent);
        sonos.restart();
        sonos.group("lounge", "bed1", "study");

        minutes(60);

        assertThat(sonos.sent).isEqualTo(before);
        assertThat(alerts).containsExactly(leftAlone(kind));
    }

    @Test
    void afterARestartAWakeStartsItsMusicAgainBeforeItsFade() {
        running(SessionKind.WAKE);
        sonos.restart();
        sonos.playing("radio_one", 25, "lounge", "bed1");
        sonos.room("lounge").playback = "STOPPED";
        sonos.room("bed1").playback = "STOPPED";

        minutes(2);

        assertThat(applied("play")).hasSize(2);
        assertThat(rampPosts(sonos)).isEqualTo(2);
    }

    @Test
    void aWakesMusicPausedJustAfterARestartIsStartedAgain() {
        running(SessionKind.WAKE);
        sonos.restart();
        minutes(1);
        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";
        sonos.cancel(LOUNGE, "paused");

        minutes(1);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void aServiceThatNeverComesBackIsGivenUpOnAfterTheEnd() {
        running(SessionKind.SLEEP);
        sonos.restart();
        sonos.listed = false;

        minutes(38);
        assertThat(alerts).containsExactly("Fade did not start", "Cannot check the music");
        minutes(35);

        assertThat(alerts).containsExactly("Fade did not start", "Cannot check the music", "Fade did not finish");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void aStoppedSessionIsNotPutBackAfterARestart(SessionKind kind) {
        running(kind);
        engine.stopSleep(USER);
        engine.stopWake(USER, ALARM);
        seconds(10);
        List<String> before = List.copyOf(sonos.sent);
        sonos.restart();
        hue.restart();

        minutes(60);

        assertThat(sonos.sent).isEqualTo(before);
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
    }

    @Test
    void aForgottenCommandWithNoFadeIsPostedAgain() {
        running(SessionKind.SLEEP);
        sonos.forget(LOUNGE);
        seconds(60);
        assertThat(rampPosts(sonos)).isEqualTo(1);
        seconds(60);

        assertThat(rampPosts(sonos)).isEqualTo(2);
    }
}
