package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What ends a session's music and lights, on its own. */
class EndTest extends Bench {

    private static final String ROOM = "sonos:lounge";

    private static final List<String> ONE = List.of("lounge");

    private Session sleeping() {
        Session session = session(SessionId.sleep(USER, NOW), sleep(ONE, List.of(LAMPS)));
        sonos.playing("radio_one", 20, "lounge");
        return session;
    }

    private void end(Session session, Integer target) {
        sim.spawn("end", () -> {
            EndActions actions = new EndActions(session, new Calls(session));
            if (target == null) {
                actions.pause(ONE);
            } else {
                actions.volume(ONE, target);
            }
        });
        sim.runNow();
    }

    private static RampRequest ramp() {
        return new RampRequest("x", "linear", null, BigDecimal.ZERO, null, null, 600_000, null, false);
    }

    private String rampOnLounge() {
        ports.sonos().startRamp("lounge", ramp());
        return sonos.ramps.get(LOUNGE).commandId;
    }

    private void command(Session session, String id) {
        session.note(ROOM, note -> note.posted(null, id, "epoch-1"));
    }

    @Test
    void aPauseIsSentToARoomStillSoundingItsMusic() {
        end(sleeping(), null);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aRoomTheSessionMayNoLongerTouchIsLeftAlone() {
        Session session = sleeping();
        session.change(SessionState::stop);

        end(session, null);

        assertThat(sonos.sent).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPauseIsNotSentToASilentRoomOrOneOfSomebodyElses(boolean silent) {
        Session session = sleeping();
        sonos.room("lounge").playback = silent ? "PAUSED" : "PLAYING";
        if (!silent) {
            sonos.room("lounge").favourite = "radio_two";
        }

        end(session, null);
        minutes(1);

        assertThat(sonos.sent).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"20, 20, true", "20, 25, true", "20, 15, false"})
    void aSleepPausesOnlyAtOrBelowTheLastLevelSeen(int now, int seen, boolean paused) {
        Session session = sleeping();
        sonos.room("lounge").volume = now;
        session.note(ROOM, note -> note.level(seen));

        end(session, null);

        assertThat(applied("pause")).hasSize(paused ? 1 : 0);
    }

    @ParameterizedTest
    @CsvSource({"20, 20, 1", "40, 40, 0", "20, -1, 0", "25, 20, 0", "15, 20, 0"})
    void aWakesVolumeIsSentWhereItsFadeWasSeenAndNotAlreadyThere(int now, int seen, int sent) {
        Session session = sleeping();
        sonos.room("lounge").volume = now;
        if (seen >= 0) {
            session.note(ROOM, note -> note.level(seen));
        }

        end(session, 40);

        assertThat(applied("volume")).hasSize(sent);
    }

    @Test
    void anOfflineRoomIsNotGivenAVolume() {
        Session session = sleeping();
        session.note(ROOM, note -> note.level(20));
        sonos.room("lounge").online = false;

        end(session, 40);

        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void whatSomebodyElseHasStoppedSinceIsNotTouched() {
        Session session = sleeping();
        sim.spawn("end", () -> {
            Calls calls = new Calls(session);
            EndActions actions = new EndActions(session, calls);
            calls.rest(java.time.Duration.ofSeconds(5));
            actions.pause(ONE);
        });
        sim.runNow();
        seconds(1);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        sonos.room("lounge").playback = "PLAYING";
        minutes(1);

        assertThat(applied("pause")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"overridden, 0", "restart, 1"})
    void aFadeSomebodyEndedMeansNoPause(String reason, int paused) {
        Session session = sleeping();
        String id = rampOnLounge();
        sonos.cancel(LOUNGE, reason);
        sonos.sent.clear();
        command(session, id);

        end(session, null);

        assertThat(applied("pause")).hasSize(paused);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aFadeThatCannotBeAskedAboutIsWaitedFor() {
        Session session = sleeping();
        command(session, rampOnLounge());

        end(session, null);
        minutes(1);

        assertThat(applied("pause")).isEmpty();
        assertThat(sim.alive()).isNotEmpty();
        sonos.cancel(LOUNGE, "restart");
        minutes(1);
        assertThat(applied("pause")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"1799, 0", "1800, 1"})
    void aSleepsPauseIsTriedForHalfAnHour(long waited, int told) {
        Session session = sleeping();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1_000);

        end(session, null);
        seconds(waited);
        sim.runNow();

        assertThat(alerts.stream().filter("Fade did not finish"::equals)).hasSize(told);
    }

    @Test
    void aPauseOvertakenBySomethingNewerNeedsNoMoreTrying() {
        Session session = sleeping();
        sonos.fail("/pause", FakeApi.Fault.FAILS, 1);

        end(session, null);
        minutes(2);

        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void anEndGivenUpBecauseTheSessionIsOverSendsNothingMore() {
        Session session = sleeping();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 1_000);
        end(session, null);

        session.halt().stop();
        minutes(40);

        assertThat(sonos.sent).hasSize(1);
        assertThat(sim.alive()).isEmpty();
        assertThat(alerts).isEmpty();
    }

    // Lights

    private final HueGroup group = HueGroup.parse(LAMPS);

    private Lights lights(Session session) {
        return new Lights(session, new Calls(session), group);
    }

    private void finish(Session session) {
        sim.spawn("finish", () -> lights(session).finish());
        sim.runNow();
    }

    private void seen(Session session, int level) {
        session.note("hue:" + LAMPS, note -> note.level(level));
    }

    @ParameterizedTest
    @CsvSource({"50, 50, 1", "50, 52, 1", "50, 53, 0", "50, 47, 0"})
    void aLightIsTurnedOffOnlyWhereItsFadeLeftIt(int now, int seen, int sent) {
        Session session = sleeping();
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(now);
        seen(session, seen);

        finish(session);

        assertThat(hue.done).hasSize(sent);
    }

    @Test
    void aWakesLightIsSetToItsTarget() {
        Session session = waker(wake(ONE, List.of(LAMPS), 10, 40, 20));

        finish(session);

        assertThat(hue.done).containsExactly("light " + LAMPS + " 40");
    }

    @ParameterizedTest
    @CsvSource({"overridden, 0", "succeeded, 0", "restart, 1"})
    void aLightWhoseFadeWasEndedOrRanOutIsNotTouched(String reason, int sent) {
        Session session = sleeping();
        ports.hue().startRamp(group, ramp());
        String id = hue.ramps.get(LAMPS).commandId;
        hue.endRamp(LAMPS, "succeeded".equals(reason) ? "succeeded" : "cancelled", reason);
        hue.sent.clear();
        hue.done.clear();
        session.note("hue:" + LAMPS, note -> note.posted(null, id, "epoch-1"));

        finish(session);

        assertThat(hue.done).hasSize(sent);
    }

    @Test
    void aLightThatCannotBeReadIsNotTurnedOffBlind() {
        Session session = sleeping();
        seen(session, 50);
        hue.listed = false;

        finish(session);
        minutes(1);
        assertThat(hue.sent).isEmpty();
        hue.listed = true;
        minutes(1);

        assertThat(hue.done).containsExactly("off " + LAMPS);
    }

    @ParameterizedTest
    @CsvSource({"SLEEP, 1799, 0", "SLEEP, 1800, 1", "WAKE, 599, 0", "WAKE, 600, 1"})
    void anOffOrALevelThatCannotBeSentIsTriedForItsTimeThenSaid(SessionKind kind, long waited, int told) {
        Session session = kind == SessionKind.SLEEP ? sleeping() : waker(wake(ONE, List.of(LAMPS), 10, 40, 20));
        hue.fail(kind == SessionKind.SLEEP ? "/off" : "/light", FakeApi.Fault.OFFLINE, 1_000);

        finish(session);
        seconds(waited);
        sim.runNow();

        assertThat(alerts.stream().filter("Fade did not finish"::equals)).hasSize(told);
    }

    @Test
    void aStoppedSessionsLightsAreNotFinished() {
        Session session = sleeping();
        session.change(SessionState::stop);

        finish(session);

        assertThat(hue.sent).isEmpty();
    }

    @Test
    void lightsWhoseServiceCannotBeHeardAreFinishedTwoMinutesPastTheirEnd() {
        Session session = sleeping();
        session.note("hue:" + LAMPS, note -> note.posted(new RampRequest(DUSK_KEY, "cubic", null,
            BigDecimal.ZERO, null, null, 1000, NOW, true), null, null));
        hue.down = true;
        sim.spawn("lights", () -> lights(session).run());
        sim.runNow();
        minutes(43);
        int tried = hue.sent.size();
        hue.down = false;
        minutes(30);

        assertThat(sim.alive()).isEmpty();
        assertThat(tried).isZero();
    }
}
