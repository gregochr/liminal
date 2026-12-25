package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Who a session is for, what it says, and exactly when it gives up. */
class BoundaryTest extends EngineFixture {

    private static final String STUDY = "rooms/study";

    private static final String HALL = "zones/hall";

    private long posts(FakeApi fake, String end) {
        return fake.sent.stream().filter(line -> line.endsWith(end)).count();
    }

    private SleepPlan sleepFor(long userId, String room, String... groups) {
        SleepPlan plan = sleep(List.of(room), List.of(groups));
        return new SleepPlan(userId, plan.rooms(), plan.favourite(), plan.hueGroups(), plan.minutes(), plan.curve());
    }

    private WakePlan wakeFor(long alarmId, String room) {
        WakePlan plan = wake(List.of(room), List.of(HALL), 10, 40, 20);
        return new WakePlan(USER, alarmId, NOW, plan.rooms(), plan.favourite(), plan.hueGroups(), plan.levels());
    }

    @Test
    void sessionsInDifferentRoomsForDifferentPeopleRunSideBySide() {
        SessionId mine = engine.startSleep(sleepFor(USER, "lounge", LAMPS)).orElseThrow();
        SessionId theirs = engine.startSleep(sleepFor(4, "bed1")).orElseThrow();
        startWake(wakeFor(USER, "study"));
        minutes(1);

        assertThat(mine).isEqualTo(SessionId.sleep(USER, NOW));
        assertThat(theirs).isEqualTo(SessionId.sleep(4, NOW));
        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE, BED, STUDY);
        assertThat(engine.sessions(4)).extracting(SessionView::id).containsExactly(theirs);
        assertThat(engine.sessions(USER)).hasSize(2);

        engine.stopSleep(USER);
        minutes(1);

        assertThat(sonos.ramps).containsOnlyKeys(BED, STUDY);
        assertThat(applied("pause")).containsOnly("pause lounge");
        assertThat(engine.sessions(USER)).extracting(view -> view.id().kind()).containsExactly(SessionKind.WAKE);
    }

    @Test
    void aPersonsSecondSleepIsRefusedWhileOneRuns() {
        engine.startSleep(sleepFor(USER, "lounge")).orElseThrow();
        minutes(1);

        assertThat(engine.startSleep(sleepFor(USER, "bed1"))).isEmpty();
        minutes(1);

        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void aWakeSaysItIsRunningOnce() {
        startWake(wake());
        minutes(1);

        assertThat(news).containsExactly("started WAKE");
        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void aWakeOverAWakeStillGettingGoingRecordsItAsSuperseded() {
        sonos.room("lounge").online = false;
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        seconds(20);

        startWake(new WakePlan(USER, ALARM + 1, NOW, List.of("lounge"), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 20)));
        sonos.room("lounge").online = true;
        minutes(1);

        assertThat(store.get(WAKE_KEY).getEndedAt()).isNotNull();
        assertThat(engine.sessions(USER)).extracting(view -> view.id().ownerId()).containsExactly(ALARM + 1);
        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).doesNotContain("Wake-up failed");
    }

    @Test
    void theSameFiringAgainStartsNothingMore() {
        startWake(wake());
        minutes(1);

        startWake(wake());
        minutes(1);

        assertThat(news).containsExactly("started WAKE");
        assertThat(applied("play")).hasSize(1);
        assertThat(store.saved).containsOnlyKeys(WAKE_KEY);
    }

    @Test
    void theScreensAreToldOnlyOfChanges() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(3);

        assertThat(progress).isNotEmpty().doesNotHaveDuplicates();
        SessionView last = progress.get(progress.size() - 1);
        assertThat(last.startAt()).isNotNull();
        assertThat(last.endAt()).isEqualTo(sonos.ramps.get(LOUNGE).endAt());
        assertThat(last.volume()).isEqualTo(sonos.room("lounge").volume);
    }

    @Test
    void aSleepsFavouriteThatIsRefusedIsSaidAndNothingFades() {
        sonos.fail("favourites/radio_one", FakeApi.Fault.UNKNOWN_KEY, 1);

        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        assertThat(news).hasSize(3).element(1).asString().startsWith("failed ").doesNotContain("did not start");
        assertThat(posts(sonos, "/ramp")).isZero();
    }

    @Test
    void aSleepsFavouriteThatNeverPlaysIsSaidAndNothingFades() {
        sonos.after = line -> {
            if (line.endsWith("radio_one")) {
                sonos.room("lounge").playback = "STOPPED";
            }
        };

        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        assertThat(news).containsExactly("started SLEEP", "failed it did not start playing", "ended SLEEP");
        assertThat(posts(sonos, "/ramp")).isZero();
    }

    private void endTwice() {
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        seconds(10);
    }

    private void toJustBeforeTheEnd(java.time.Instant end) {
        sim.run(Duration.between(sim.clock.instant(), end).minusMillis(500));
    }

    @Test
    void aFadeThatCannotBePutBackIsFinishedExactlyAtItsEnd() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        java.time.Instant end = sonos.ramps.get(LOUNGE).endAt();
        endTwice();

        toJustBeforeTheEnd(end);
        assertThat(applied("pause")).isEmpty();
        seconds(1);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void afterARestartAFadeThatCannotBePostedIsStillFinishedAtItsEnd() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        java.time.Instant end = sonos.ramps.get(LOUNGE).endAt();
        sonos.restart();
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 10_000);

        toJustBeforeTheEnd(end);
        assertThat(applied("pause")).isEmpty();
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(alerts).containsExactly("Fade did not start");
    }

    @Test
    void aRegroupedFadeSaysWhy() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.group("lounge", "study");
        endTwice();
        minutes(40);

        assertThat(bodies).containsExactly("3 The fade of the music was left alone, because the rooms have been "
            + "regrouped.");
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aRoomThatNeverComesBackAfterARestartIsSaid() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.restart();
        sonos.listed = false;

        minutes(45);
        sonos.listed = true;
        minutes(10);

        assertThat(alerts).containsExactly("Fade did not start", "Cannot check the music");
        assertThat(posts(sonos, "/ramp")).isEqualTo(1);
        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aPauseThatCannotBeDoneIsTriedForHalfAnHourThenSaidAndLeft() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        endTwice();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 10_000);

        minutes(65);
        long tried = posts(sonos, "/pause");
        minutes(10);

        // Every 15 seconds for half an hour.
        assertThat(tried).isBetween(100L, 122L);
        assertThat(posts(sonos, "/pause")).isEqualTo(tried);
        assertThat(bodies).containsExactly("3 liminal could not finish the fade of the music.");
    }

    @Test
    void aSleepPausedByHandJustAfterARestartStaysPaused() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.restart();
        seconds(20);

        sonos.cancel(LOUNGE, "paused");
        minutes(40);

        assertThat(posts(sonos, "/ramp")).isEqualTo(2);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFadeTakenUpAndLostAtOnceIsPostedAsItWasLastSeen() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        FakeRamp first = sonos.ramps.get(LOUNGE);
        engine.shutdown();
        seconds(1);
        engine = engine();
        engine.resume();
        seconds(1);

        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);

        assertThat(sonos.ramps.get(LOUNGE).startAt).isEqualTo(first.startAt);
        assertThat(sonos.ramps.get(LOUNGE).durationMs).isEqualTo(first.durationMs);
    }

    @Test
    void aFadeWhoseAnswerWasLostIsStillKnownByItsCommand() {
        sonos.fail("/ramp", FakeApi.Fault.LOST, 1);
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(2);

        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";
        sonos.cancel(LOUNGE, "paused");
        minutes(1);

        // The command was known: its pause was seen, the music started again once and faded once more.
        assertThat(posts(sonos, "/ramp")).isEqualTo(2);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void theLightsAreAskedAgainUntilTheStopIsDone(String kind) {
        if ("SLEEP".equals(kind)) {
            startSleep(sleep(List.of(), List.of(LAMPS)));
        } else {
            startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        }
        minutes(1);
        hue.fail("SLEEP".equals(kind) ? "/off" : "/ramp", FakeApi.Fault.OFFLINE, 3);

        engine.stopSleep(USER);
        engine.stopWake(USER, ALARM);
        minutes(1);

        assertThat(hue.ramps).isEmpty();
        assertThat(hue.done).filteredOn(line -> line.startsWith("SLEEP".equals(kind) ? "off" : "delete"))
            .isNotEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void anotherClientsFadeDoesNotKeepAStopFromLanding() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        FakeRamp theirs = sonos.ramps.get(LOUNGE);
        sonos.after = line -> {
            if (line.endsWith("/pause")) {
                theirs.key = "cinelight-1";
                sonos.ramps.put(LOUNGE, theirs);
            }
        };

        engine.stopSleep(USER);
        minutes(2);

        assertThat(posts(sonos, "/pause")).isBetween(1L, 2L);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aRoomStillPlayingIsNotSilent() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.cancel(LOUNGE, "deleted");
        sonos.fail("/pause", FakeApi.Fault.STALE, 3);

        engine.stopSleep(USER);
        seconds(20);

        assertThat(posts(sonos, "/pause")).isGreaterThanOrEqualTo(4);
        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void aSpeakerHeldBelowTheStartVolumeByItsCapCountsAsLoudEnough() {
        sonos.room("lounge").cap = 5;
        sonos.playing("radio_one", 5, "lounge");

        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(1);

        assertThat(applied("play")).isEmpty();
        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE);
    }

    @Test
    void musicPlayingQuietlyInARoomWithNoCapIsPlayedAgain() {
        sonos.room("lounge").cap = null;
        sonos.playing("radio_one", 5, "lounge");

        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(1);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aPlayThatWasDoneIsTheWakeEvenIfTheSpeakerStaysQuiet() {
        sonos.after = line -> {
            if (line.endsWith("radio_one")) {
                sonos.room("lounge").volume = 1;
            }
        };

        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(2);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aWakesLightsThatCannotBeSetAreTriedNoLongerThanItsDeadline() {
        hue.fail("/light", FakeApi.Fault.OFFLINE, 10_000);
        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 0));

        minutes(11);
        long tried = posts(hue, "/light");
        minutes(20);

        assertThat(tried).isGreaterThan(5);
        assertThat(posts(hue, "/light")).isEqualTo(tried);
        assertThat(alerts).containsExactly("Lights did not start");
        assertThat(bodies.get(0)).contains("lamps");
    }

    @Test
    void theFirstViewThatListsNoRoomsIsNotTheSnapshot() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        engine.shutdown();
        seconds(1);
        engine = engine();
        news.clear();
        sonos.listed = false;
        engine.resume();
        seconds(1);
        sonos.listed = true;

        engine.resume();
        seconds(1);

        assertThat(news).containsExactly("started SLEEP");
    }

    @Test
    void aSessionTakenUpHasOnlyTheRoomsItsFadeIsStillIn() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(1);
        sonos.group("lounge");
        sonos.ramps.remove(BED);
        engine.shutdown();
        seconds(1);
        engine = engine();

        engine.resume();
        minutes(1);
        engine.stopWake(USER, ALARM);
        minutes(1);

        assertThat(sonos.sent).doesNotContain("PUT /v1/rooms/bed1/volume");
        assertThat(applied("pause")).containsOnly("pause lounge", "pause bed1");
    }
}
