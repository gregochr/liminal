package org.gregochr.liminal.session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Which parts a session is started with, and what it waits for before its first call. */
class RunnerTest extends Bench {

    private final List<Session> run = new ArrayList<>();

    @AfterEach
    void endWhatRuns() {
        // No engine knows these sessions: nothing else would end them.
        run.forEach(Session::abandon);
    }

    private Session start(Session session, boolean isNew) {
        run.add(session);
        new SessionRunner().start(session, isNew);
        return session;
    }

    @ParameterizedTest
    @CsvSource({"true, true, 2", "true, false, 1", "false, true, 1", "false, false, 1"})
    void eachThingASessionHasIsAPartAndASessionWithNothingHasOne(boolean rooms, boolean lights, int parts) {
        Session session = sleeper();
        session.change(now -> now.take(rooms ? List.of() : List.of("lounge", "bed1"),
            lights ? List.of() : List.of(LAMPS)));
        List<String> names = new ArrayList<>();
        ports = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(), ports.nanos(),
            ports.pause(), (name, work) -> names.add(name));
        Session spawned = session(session.id(), sleep());
        spawned.change(now -> now.take(rooms ? List.of() : List.of("lounge", "bed1"),
            lights ? List.of() : List.of(LAMPS)));

        new SessionRunner().start(spawned, false);

        assertThat(spawned.state().parts()).isEqualTo(parts);
        assertThat(names.stream().filter(name -> name.endsWith(" music"))).hasSize(rooms ? 1 : 0);
        assertThat(names.stream().filter(name -> name.contains(" hue:"))).hasSize(lights ? 1 : 0);
        assertThat(names.stream().filter(name -> name.endsWith(" nothing"))).hasSize(!rooms && !lights ? 1 : 0);
        assertThat(names).noneMatch(name -> name.endsWith("save watch"));
    }

    @Test
    void aPartThatWasOverIsNotStartedAgain() {
        Session session = sleeper();
        session.settle("music");

        start(session, false);
        seconds(10);

        assertThat(applied("play")).isEmpty();
    }

    private void hangingSave(Duration length) {
        boolean[] first = {true};
        store.before = () -> {
            if (first[0]) {
                first[0] = false;
                sim.await(new org.gregochr.liminal.homecontrol.StopSignal(), length);
            }
        };
    }

    @ParameterizedTest
    @ValueSource(longs = {9, 11})
    void aWakeWaitsForItsSaveNoLongerThanTenSeconds(long after) {
        hangingSave(Duration.ofMinutes(5));

        start(waker(wake()), true);
        seconds(after);

        assertThat(applied("play")).hasSize(after > 10 ? 1 : 0);
        assertThat(alerts).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {59, 90})
    void aSleepWaitsForItsSaveAndSaysAfterAMinuteThatItIsStillTrying(long after) {
        hangingSave(Duration.ofMinutes(5));

        start(sleeper(), true);
        seconds(after);

        assertThat(applied("play")).isEmpty();
        assertThat(alerts).hasSize(after > 60 ? 1 : 0);
    }

    @Test
    void aSleepHaltedBeforeItIsSavedDoesNothing() {
        hangingSave(Duration.ofSeconds(30));
        Session session = start(sleeper(), true);
        seconds(5);

        session.halt().stop();
        minutes(2);

        assertThat(sonos.sent).isEmpty();
        assertThat(hue.sent).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyASleepIsGivenUpForWantOfItsSave(boolean sleeping) {
        store.failures = 100_000;

        start(sleeping ? sleeper() : waker(wake()), true);
        minutes(11);

        assertThat(alerts.contains("Sleep timer failed")).isEqualTo(sleeping);
        assertThat(applied("play")).hasSize(sleeping ? 0 : 1);
        store.failures = 0;
    }

    @Test
    void aStoppedSessionsPartStopsAgainWhatItMayHaveSetGoing() {
        sonos.slow("/favourites/radio_one", 30);
        Session session = start(sleeper(), false);
        seconds(5);

        session.pressed(sim.clock.instant(), false);
        session.stop(java.util.Map.of());
        minutes(2);

        assertThat(applied("pause")).isNotEmpty();
        assertThat(session.state().running()).isFalse();
    }

    @Test
    void aWakeThatCannotBeSavedIsNotSaidToBeASleepStillTrying() {
        hangingSave(Duration.ofMinutes(5));

        start(waker(wake()), true);
        seconds(90);

        assertThat(alerts).isEmpty();
    }

    @Test
    void aSleepSavedPromptlyOrSilencedIsNotSaidToBeStillTrying() {
        start(sleeper(), true);
        seconds(90);

        assertThat(alerts).isEmpty();
    }

    @Test
    void aWakeHaltedBeforeItsSaveReturnsStartsNothing() {
        hangingSave(Duration.ofSeconds(5));
        Session session = start(waker(wake()), true);
        sim.runNow();

        session.halt().stop();
        seconds(30);

        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aPartOfAnAbandonedSessionIsNotRecordedAsOverSoThatARestartRunsIt() {
        Session session = start(sleeper(), false);
        seconds(5);

        session.abandon();
        minutes(1);

        assertThat(session.settled("music")).isFalse();
    }
}
