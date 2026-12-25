package org.gregochr.liminal.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** What the app is told by the engine once it is joined to it. */
class JoinTest extends EngineFixture {

    private WakeRuns runs;

    @BeforeEach
    void makeRuns() {
        engine.resume();
        runs = wakeRuns();
        wakes.put(ALARM, wake(List.of("lounge"), List.of(), 10, 40, 20));
    }

    /** A new engine that has not yet been able to read what was saved. */
    private void restartWithTheDatabaseDown(int failures) {
        engine.shutdown();
        seconds(1);
        engine = engine();
        store.failures = failures;
        engine.resume();
    }

    private Shown shown() {
        return engine.shown(USER).getFirst();
    }

    @Test
    void aFiringIsSavedOnceItsWakeIsAndAFiringBegunTwiceSharesThat() {
        CompletableFuture<Fired> first = runs.fire(ALARM, USER, NOW);
        CompletableFuture<Fired> twice = runs.fire(ALARM, USER, NOW);
        assertThat(first).isNotDone();
        assertThat(twice).isSameAs(first);

        seconds(5);

        assertThat(first).isCompletedWithValue(Fired.SAVED);
        assertThat(runs.fire(ALARM, USER, NOW)).isNotCompleted();
        seconds(5);
        assertThat(runs.fire(ALARM, USER, NOW)).isNotCompleted();
    }

    @Test
    void aFiringAlreadyRungOrSavedComesToSaved() {
        runs.fire(ALARM, USER, NOW);
        seconds(5);

        CompletableFuture<Fired> again = wakeRuns().fire(ALARM, USER, NOW);
        seconds(1);

        assertThat(again).isCompletedWithValue(Fired.SAVED);
    }

    @Test
    void aFiringStoppedBeforeItsSettingsAreReadIsCancelledAndThereWasSomethingToStop() {
        CompletableFuture<Fired> firing = runs.fire(ALARM, USER, NOW);

        CompletableFuture<StopOutcome> outcome = runs.stop(USER, ALARM);

        assertThat(firing).isCompletedWithValue(Fired.CANCELLED);
        assertThat(outcome).isCompletedWithValue(StopOutcome.STOPPING);
        assertThat(runs.stop(USER, ALARM)).isCompletedWithValue(StopOutcome.NO_SESSION);
    }

    @Test
    void aStopThatArrivesAsTheSettingsAreFoundEmptyIsNotFollowedByAFailedAlarm() {
        WakeRuns[] stopping = new WakeRuns[1];
        stopping[0] = new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> {
                stopping[0].stop(USER, alarmId);
                return Optional.empty();
            });

        CompletableFuture<Fired> firing = stopping[0].fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(firing).isCompletedWithValue(Fired.CANCELLED);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFiringReplacedByALaterOneIsCancelled() {
        CompletableFuture<Fired> first = runs.fire(ALARM, USER, NOW.minusSeconds(30));
        CompletableFuture<Fired> second = runs.fire(ALARM, USER, NOW);

        assertThat(first).isCompletedWithValue(Fired.CANCELLED);
        assertThat(second).isNotDone();
    }

    @Test
    void aWakeStoppedBeforeItIsSavedIsCancelled() {
        store.failures = 1000;
        CompletableFuture<Fired> firing = runs.fire(ALARM, USER, NOW);
        seconds(5);
        assertThat(firing).isNotDone();

        runs.stop(USER, ALARM);

        assertThat(firing).isCompletedWithValue(Fired.CANCELLED);
        store.failures = 0;
    }

    @Test
    void aWakeThatCannotBeSavedByItsDeadlineRingsAndComesToUnsaved() {
        store.failures = 100_000;
        CompletableFuture<Fired> firing = runs.fire(ALARM, USER, NOW);

        minutes(11);

        assertThat(firing).isCompletedWithValue(Fired.UNSAVED);
        assertThat(applied("play")).hasSize(1);
        store.failures = 0;
    }

    @Test
    void aFiringWithNothingToRingIsGivenUp() {
        wakes.clear();
        CompletableFuture<Fired> nothing = runs.fire(ALARM, USER, NOW);
        seconds(1);
        CompletableFuture<Fired> missed = runs.fire(ALARM, USER, NOW.minus(Duration.ofMinutes(20)));
        seconds(1);

        assertThat(nothing).isCompletedWithValue(Fired.GIVEN_UP);
        assertThat(missed).isCompletedWithValue(Fired.GIVEN_UP);
    }

    @Test
    void aShutdownLeavesAFiringUnsettledAndReadsItsSettingsNoMore() {
        WakeRuns unread = new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> {
                throw new IllegalStateException("database down");
            });
        CompletableFuture<Fired> firing = unread.fire(ALARM, USER, NOW);
        seconds(20);

        unread.close();
        engine.shutdown();
        minutes(11);

        assertThat(firing).isNotDone();
        assertThat(unread.waking(USER)).isEmpty();
        assertThat(sim.alive()).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFiringStillBeingReadIsNamedToItsOwnerOnly() {
        runs.fire(ALARM, USER, NOW);

        assertThat(runs.waking(USER)).containsExactly(new WakeRuns.Waking(ALARM, NOW));
        assertThat(runs.waking(USER + 1)).isEmpty();
        seconds(5);
        assertThat(runs.waking(USER)).isEmpty();
    }

    @Test
    void aStopPressedBeforeTheSavedSessionsAreReadIsCarriedOutAndTheSessionNotTakenUp() {
        startWake(wake());
        seconds(30);
        restartWithTheDatabaseDown(3);
        assertThat(engine.loaded()).isFalse();

        CompletableFuture<StopOutcome> outcome = engine.stopWake(USER, ALARM);
        assertThat(outcome).isCompletedWithValue(StopOutcome.STOPPING);
        minutes(1);

        assertThat(engine.loaded()).isTrue();
        assertThat(applied("pause")).contains("pause lounge");
        assertThat(sonos.room("lounge").playback).isNotEqualTo("PLAYING");
        assertThat(sonos.room("bed1").playback).isNotEqualTo("PLAYING");
        assertThat(applied("play")).hasSize(1);
        assertThat(store.get(WAKE_KEY).getStoppedAt()).isNotNull();
    }

    @Test
    void anotherUsersStopBeforeTheSessionsAreReadLeavesTheWakePlaying() {
        startWake(wake());
        seconds(30);
        restartWithTheDatabaseDown(3);

        engine.stopWake(USER + 1, ALARM);
        minutes(1);

        assertThat(engine.loaded()).isTrue();
        assertThat(applied("pause")).isEmpty();
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(store.get(WAKE_KEY).getStoppedAt()).isNull();
    }

    @Test
    void itsOwnersStopBeforeTheSessionsAreReadIsCarriedOutThoughAnotherAskedToo() {
        startWake(wake());
        seconds(30);
        restartWithTheDatabaseDown(3);

        engine.stopWake(USER, ALARM);
        engine.stopWake(USER + 1, ALARM);
        minutes(1);

        assertThat(sonos.room("lounge").playback).isNotEqualTo("PLAYING");
        assertThat(store.get(WAKE_KEY).getStoppedAt()).isNotNull();
    }

    @Test
    void anotherUsersStopTouchesNeitherARunningWakeNorOneStillBeingRead() {
        startWake(wake());
        seconds(30);
        assertThat(engine.stopWake(USER + 1, ALARM)).isCompletedWithValue(StopOutcome.NO_SESSION);
        CompletableFuture<Fired> firing = runs.fire(ALARM + 1, USER, ports.now());

        runs.stop(USER + 1, ALARM + 1);

        assertThat(firing).isNotDone();
        assertThat(runs.waking(USER)).extracting(WakeRuns.Waking::alarmId).containsExactly(ALARM + 1);
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aSleepStoppedBeforeItIsReadIsPausedAndItsLightsPutOut() {
        startSleep(sleep());
        seconds(30);
        restartWithTheDatabaseDown(3);

        assertThat(engine.stopSleep(USER)).isCompletedWithValue(StopOutcome.STOPPING);
        minutes(1);

        assertThat(applied("pause")).contains("pause lounge");
        assertThat(sonos.room("lounge").playback).isNotEqualTo("PLAYING");
        assertThat(sonos.room("bed1").playback).isNotEqualTo("PLAYING");
        assertThat(hue.done).contains("off " + LAMPS);
    }

    @Test
    void aStopBeforeTheReadDoesNotReachASessionThatStartedAfterItOrOneReadLater() {
        restartWithTheDatabaseDown(3);
        engine.stopWake(USER, ALARM);
        seconds(1);
        wakes.put(ALARM, new WakePlan(USER, ALARM, ports.now(), List.of("lounge"), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 20)));
        store.saved.put("wake-7-" + ports.now().getEpochSecond(), Records.of(SessionId.wake(ALARM, ports.now()),
            wakes.get(ALARM), ports.now(), ports.now().plus(Duration.ofMinutes(10))));

        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(applied("pause")).isEmpty();
        assertThat(engine.stopWake(USER, ALARM + 1)).isCompletedWithValue(StopOutcome.NO_SESSION);
    }

    @Test
    void aWakeIsShownStartingThenRunningThenEndedWithItsTargetAndForgottenAfterAnHour() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 3);
        startWake(wake());
        seconds(1);
        assertThat(shown().progress()).isEqualTo(Shown.Progress.STARTING);
        assertThat(shown().targetVolume()).isEqualTo(40);
        assertThat(shown().startedAt()).isEqualTo(NOW);

        minutes(1);
        assertThat(shown().progress()).isEqualTo(Shown.Progress.RUNNING);
        minutes(31);
        assertThat(shown().progress()).isEqualTo(Shown.Progress.ENDED);
        assertThat(engine.sessions(USER)).isEmpty();
        assertThat(engine.shown(USER + 1)).isEmpty();

        minutes(61);
        assertThat(engine.shown(USER)).isEmpty();
    }

    @Test
    void aStoppedSessionIsShownStoppingUntilItsStopLandsAndThenNotAtAll() {
        startSleep(sleep());
        seconds(30);
        assertThat(shown().targetVolume()).isNull();
        sonos.room("lounge").online = false;

        engine.stopSleep(USER);
        seconds(10);
        assertThat(shown().progress()).isEqualTo(Shown.Progress.STOPPING);

        sonos.room("lounge").online = true;
        seconds(20);
        assertThat(engine.shown(USER)).isEmpty();
    }

    @Test
    void aStopThatGaveUpLeavesTheSessionToBeStoppedAgain() {
        startSleep(sleep());
        seconds(30);
        sonos.room("lounge").online = false;

        engine.stopSleep(USER);
        minutes(3);

        assertThat(alerts).contains("Could not stop");
        assertThat(shown().progress()).isEqualTo(Shown.Progress.ENDED);
        sonos.room("lounge").online = true;
    }

    @Test
    void aWakeOfLightsAloneLeavesNothingToStopOnceItEnds() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        seconds(5);
        assertThat(shown().progress()).isEqualTo(Shown.Progress.RUNNING);

        minutes(40);

        assertThat(engine.shown(USER)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(SessionKind.class)
    void onlyAWakeWhoseMusicCannotBeStartedReachesTheScreensAsAFailedWake(SessionKind kind) {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1000);
        if (kind == SessionKind.WAKE) {
            startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        } else {
            startSleep(sleep(List.of("lounge"), List.of()));
        }

        minutes(11);

        Optional<String> wakeFailed = news.stream()
            .filter("failed liminal could not play your wake-up music."::equals).findFirst();
        assertThat(wakeFailed.isPresent()).isEqualTo(kind == SessionKind.WAKE);
    }
}
