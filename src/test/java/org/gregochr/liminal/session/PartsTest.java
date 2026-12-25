package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The small decisions of a session, asked of each on its own. */
class PartsTest extends Bench {

    private static final String LAMP = "hue:" + LAMPS;

    private final Reads reads = new Reads();

    private Gap gapOf(Session session, ServiceKind service) {
        return Gap.of(session, LAMP, reads, service);
    }

    private Session forgotten(long durationMs, String epoch) {
        ports = new SessionPorts(ports.sonos(), ports.hue(), service -> new FollowedState(epoch, Map.of()),
            ports.clock(), ports.nanos(), ports.pause(), ports.spawner());
        Session session = sleeper();
        session.note(LAMP, note -> note.posted(new org.gregochr.liminal.homecontrol.RampRequest(SLEEP_KEY, "cubic",
            null, java.math.BigDecimal.ZERO, null, null, durationMs, NOW, true), "command-1", "epoch-1"));
        reads.lookup = new CommandLookup.NotFound();
        return session;
    }

    @Test
    void aRoomWithNoCommandIsOpenWithoutAsking() {
        assertThat(gapOf(sleeper(), ServiceKind.HUE)).isEqualTo(Gap.OPEN);
        assertThat(reads.lookups).isZero();
    }

    @ParameterizedTest
    @CsvSource({"1000, epoch-1, DONE", "1000, epoch-2, OPEN", "900000, epoch-1, OPEN", "1000, , UNREAD"})
    void aForgottenCommandRanOutOnlyInTheSameRunAndPastItsEnd(long durationMs, String epoch, Gap expected) {
        Session session = forgotten(durationMs, epoch);
        seconds(60);

        assertThat(gapOf(session, ServiceKind.HUE)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(value = {"HUE, succeeded, -, -, DONE", "HUE, running, -, -, UNREAD",
        "HUE, cancelled, overridden, -, OVER", "HUE, cancelled, all-off, -, OVER",
        "HUE, cancelled, external-change, -, OVER", "SONOS, cancelled, external-change, -, OPEN",
        "SONOS, cancelled, paused, command-2, OVER", "SONOS, cancelled, paused, -, OPEN",
        "SONOS, cancelled, restart, command-2, OPEN", "SONOS, failed, replaced, -, OPEN"}, nullValues = "none")
    void whatBecameOfACommandSaysWhoseDoingItWas(ServiceKind service, String status, String reason, String by,
            Gap expected) {
        Session session = forgotten(1000, "epoch-1");
        reads.lookup = "running".equals(status)
            ? new CommandLookup.Found(new org.gregochr.liminal.homecontrol.CommandOutcome("command-1", "ramp",
                "running", null, null, "liminal", null, null, null, null))
            : ended(status, "-".equals(reason) ? null : reason, "-".equals(by) ? null : by);

        assertThat(gapOf(session, service)).isEqualTo(expected);
    }

    @Test
    void aServiceThatCannotBeAskedIsNotRead() {
        Session session = forgotten(1000, "epoch-1");
        reads.lookup = new CommandLookup.Unavailable();

        assertThat(gapOf(session, ServiceKind.HUE)).isEqualTo(Gap.UNREAD);
    }

    @ParameterizedTest
    @CsvSource({"119, 0", "120, 1"})
    void aWakesServiceUnheardForTwoMinutesIsToldOnce(long unheard, int told) {
        Silence silence = new Silence(waker(wake()), "the music");

        silence.heardAfter(Duration.ofSeconds(unheard));
        silence.heardAfter(Duration.ofSeconds(unheard));
        sim.runNow();

        assertThat(alerts).hasSize(told);
    }

    @ParameterizedTest
    @CsvSource({"599, 0", "600, 1"})
    void aSleepsServiceUnheardForTenMinutesIsTold(long unheard, int told) {
        new Silence(sleeper(), "the music").heardAfter(Duration.ofSeconds(unheard));
        sim.runNow();

        assertThat(alerts).hasSize(told);
    }

    @ParameterizedTest
    @CsvSource({"119, 600, false", "120, 120, true", "120, 119, false", "300, 300, true"})
    void aFadeIsGivenUpTwoMinutesPastItsEndWhenItHasNotBeenHeardFor(long past, long unheard, boolean over) {
        Silence silence = new Silence(sleeper(), "the music");
        seconds(past);

        assertThat(silence.over(NOW, Duration.ofSeconds(unheard))).isEqualTo(over);
    }

    @Test
    void aSessionIsForgottenOnceItHasBeenOverForAnHour() {
        Registry registry = new Registry();
        Session ran = sleeper();
        Session running = session(new SessionId(SessionKind.SLEEP, 4, NOW.getEpochSecond()), sleep(List.of("study"),
            List.of("zones/hall")));
        registry.add(ran);
        registry.add(running);
        ran.change(state -> state.over(NOW));
        running.change(state -> state.enlist(1));

        registry.forget(NOW.plus(Duration.ofHours(1)).minusSeconds(1));
        assertThat(registry.all()).containsExactly(ran, running);
        registry.forget(NOW.plus(Duration.ofHours(1)));

        assertThat(registry.all()).containsExactly(running);
    }

    @Test
    void aNewerSessionTakesLightsAloneFromAnOlder() {
        Registry registry = new Registry();
        Session older = sleeper();
        registry.add(older);
        Session newer = waker(wake(List.of("study"), List.of(LAMPS), 10, 40, 20));

        List<Registry.Taken> taken = registry.add(newer);

        assertThat(taken).containsExactly(new Registry.Taken(older, false));
        assertThat(older.state().lights()).isEmpty();
        assertThat(newer.predecessors()).containsExactly(older);
    }

    @Test
    void aPressForgetsWhatTheOneBeforeHadDone() {
        Session session = sleeper();
        session.unapplied().put(LAMP, 30);
        session.keep(org.gregochr.liminal.model.SavedSession::getLanded,
            org.gregochr.liminal.model.SavedSession::setLanded, LAMP, true);
        session.couldNotStop("LIVE", "the music", "lounge");

        session.pressed(NOW.plusSeconds(5), false);
        session.couldNotStop("LIVE", "the music", "lounge");
        sim.runNow();

        assertThat(session.unapplied()).isEmpty();
        assertThat(session.saved(org.gregochr.liminal.model.SavedSession::getLanded)).isEmpty();
        assertThat(alerts).containsExactly("Could not stop", "Could not stop");
    }

    @Test
    void whatASavedSessionSaysOfRoomsAndLightsIsWhatItStillHas() {
        Session session = sleeper();
        session.change(state -> state.take(List.of("bed1"), List.of(LAMPS)));

        assertThat(session.record().getRooms()).isEqualTo("lounge");
        assertThat(session.record().getLights()).isEmpty();
    }

    @Test
    void aShutdownSilencesASessionAndSavesNothingMore() {
        Session session = sleeper();

        session.abandon();
        session.save();
        session.alert("Anything", "x");
        sim.runNow();

        assertThat(session.abandoned()).isTrue();
        assertThat(session.quiet().stopped()).isTrue();
        assertThat(session.halt().stopped()).isTrue();
        assertThat(alerts).isEmpty();
        assertThat(store.saved).isEmpty();
    }

    @Test
    void aStoppedSessionIsSilentButForWhatItCouldNotStop() {
        Session session = sleeper();
        session.stop(Map.of());

        session.alert("Anything", "x");
        session.alertOnce("Else", "x");
        sim.runNow();

        assertThat(alerts).isEmpty();
    }

    @Test
    void anAlertOnceIsSaidOnce() {
        Session session = sleeper();

        session.alertOnce("Else", "x");
        session.alertOnce("Else", "x");
        sim.runNow();

        assertThat(alerts).containsExactly("Else");
    }

    @Test
    void aStopWithoutASessionSaysSo() {
        engine.resume();

        assertThat(engine.stopSleep(USER).join()).isEqualTo(StopOutcome.NO_SESSION);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLevelIsOnlySeenWhereALightSaysWhetherItIsOn(boolean on) {
        assertThat(Kept.level(Optional.of(at(lamp(on, 41))))).contains(on ? 41 : Note.OFF);
        assertThat(Kept.level(Optional.of(at(room("PLAYING", "radio_one", 3, List.of("lounge")))))).isEmpty();
        assertThat(Kept.level(Optional.<ResourceState>empty())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"10, 40, 20, true", "40, 40, 20, false", "41, 40, 20, false", "10, 40, 0, false"})
    void aWakeRisesOnlyWhereItHasSomewhereToGoAndTimeToGetThere(int start, int target, int minutes, boolean rises) {
        assertThat(new WakePlan.Levels(start, target, minutes).rises()).isEqualTo(rises);
    }

    @ParameterizedTest
    @CsvSource({"0, 10", "5, 17", "10, 25", "20, 40", "30, 40", "-5, 10"})
    void aWakeIsAsLoudAsItsCurveHasGot(long minutes, int level) {
        assertThat(new WakePlan.Levels(10, 40, 20).at(Duration.ofMinutes(minutes))).isEqualTo(level);
    }

    @Test
    void theRoomAFadeGoesOnIsTheOneThatHasItAlready() {
        var has = new ResourceState(room("PLAYING", "radio_one", 30, List.of("bed1")), null,
            member("key", NOW, 1000, 0));
        var other = new ResourceState(room("PLAYING", "radio_one", 30, List.of("lounge")), null,
            member("other", NOW, 1000, 0));
        var state = new org.gregochr.liminal.homecontrol.ServiceState(Map.of(LOUNGE, other, BED, has));

        assertThat(Rooms.lead(Optional.of(state), List.of("lounge", "bed1"), "key")).isEqualTo("bed1");
        assertThat(Rooms.lead(Optional.of(state), List.of("lounge", "bed1"), "none")).isEqualTo("lounge");
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, true", "TRANSITIONING, true", "PAUSED, false", "STOPPED, false"})
    void aRoomSoundsWhileItPlaysOrIsAboutTo(String playback, boolean sounds) {
        var state = new org.gregochr.liminal.homecontrol.ServiceState(
            Map.of(LOUNGE, at(room(playback, "x", 1, List.of("lounge")))));

        assertThat(Rooms.sounding(state, "lounge")).isEqualTo(sounds);
        assertThat(Rooms.sounding(state, "bed1")).isFalse();
    }

    @Test
    void anAskForMoreLightsCountsEachOnce() {
        Session session = sleeper();
        HueGroup group = HueGroup.parse(LAMPS);
        assertThat(session.ask(Map.of(SessionState.light(group.path()), new Stops.Reason(Stopping.Mode.LIVE, null))))
            .containsExactly(LAMP);

        assertThat(session.ask(Map.of(LAMP, new Stops.Reason(Stopping.Mode.LIVE, null)))).isEmpty();
        assertThat(session.state().quieting()).isEqualTo(1);
    }
}
