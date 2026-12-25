package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A person's wish wins and is remembered: one test for each fault the two reviews found in that. */
class ReviewPersonTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private void restartAfter(Duration away) {
        engine.shutdown();
        sim.run(away);
        engine = engine();
        engine.resume();
        seconds(1);
    }

    private static WakePlan lounge(int start, int target, int minutes) {
        return wake(ONE, List.of(), start, target, minutes);
    }

    @Test
    void musicThatIsOverIsNotStartedAgainAfterARestart() {
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        minutes(1);
        sonos.room("lounge").favourite = "radio_two";
        minutes(1);

        engine.shutdown();
        // Silent by the time it is taken up again: without the save it would look like a loss.
        sonos.room("lounge").playback = "STOPPED";
        seconds(1);
        engine = engine();
        engine.resume();
        minutes(3);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void theLossesAreRememberedOverARestart() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        sonos.room("lounge").playback = "STOPPED";
        minutes(2);

        restartAfter(Duration.ofSeconds(1));
        sonos.room("lounge").playback = "STOPPED";
        minutes(3);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted", "Wake-up music stopped");
    }

    @Test
    void aRoomIsSavedAsPlayedBeforeItsPlayIsSent() {
        List<String> saved = new ArrayList<>();
        sonos.before = line -> {
            if (line.endsWith("/favourites/radio_one") && saved.isEmpty()) {
                seconds(1);
                saved.add(store.get(WAKE_KEY).getPlayed());
            }
        };

        startWake(wake(BOTH, List.of(), 10, 40, 20));
        minutes(1);

        assertThat(saved).singleElement().asString().contains("bed1", "lounge");
    }

    @Test
    void otherMusicChosenIsNotPlayedOver() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        sonos.room("lounge").favourite = "radio_two";

        minutes(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(sonos.room("lounge").favourite).isEqualTo("radio_two");
        assertThat(alerts).isEmpty();
    }

    @Test
    void otherMusicChosenWhileLostMusicIsSoughtEndsTheSeeking() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 100);
        sonos.room("lounge").playback = "STOPPED";
        seconds(60);
        assertThat(alerts).containsExactly("Wake-up music restarted");
        sonos.room("lounge").favourite = "radio_two";
        sonos.room("lounge").playback = "PLAYING";
        seconds(20);
        int tried = sonos.sent.size();

        minutes(5);

        assertThat(sonos.sent).hasSize(tried);
    }

    @Test
    void aDecksPauseDuringTheFadeIsNotUndone() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());

        minutes(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(sonos.room("lounge").playback).isNotEqualTo("PLAYING");
    }

    @Test
    void aDecksPauseAfterTheFadeIsNotUndone() {
        startWake(lounge(10, 40, 1));
        minutes(3);
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());

        minutes(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void musicLostAfterTheFadeComesBackAsItWasLastHeard() {
        startWake(lounge(10, 40, 1));
        minutes(3);
        sonos.room("lounge").volume = 10;
        minutes(1);
        sonos.room("lounge").playback = "STOPPED";

        minutes(2);

        // What a person turned it down to is kept.
        assertThat(applied("play")).hasSize(2);
        assertThat(sonos.room("lounge").volume).isEqualTo(10);
    }

    @Test
    void aWakeThatDoesNotRiseLeavesAVolumeTurnedDown() {
        startWake(lounge(40, 40, 0));
        minutes(1);
        sonos.room("lounge").volume = 8;

        minutes(30);

        assertThat(sonos.room("lounge").volume).isEqualTo(8);
    }

    @Test
    void aWakeThatDoesNotRiseHasNoEndToFinish() {
        startWake(lounge(40, 40, 0));
        minutes(1);
        sonos.down = true;

        minutes(60);

        assertThat(alerts).doesNotContain("Fade did not finish");
    }

    @Test
    void aVolumeTurnedDownWhileLiminalWasAwayIsNotOverridden() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        engine.shutdown();
        sonos.ramps.clear();
        sonos.room("lounge").volume = 8;
        sim.run(Duration.ofMinutes(20));
        sonos.restart();
        engine = engine();
        engine.resume();

        minutes(10);

        assertThat(sonos.room("lounge").volume).isEqualTo(8);
    }

    @Test
    void theEndVolumeGoesByTheLevelTheBrokenFadeLeft() {
        startWake(lounge(10, 40, 20));
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        // Written by the fade after it was last looked at, and then it failed.
        sonos.room("lounge").volume = 30;
        sonos.endRamp(LOUNGE, "failed", null);

        minutes(30);

        assertThat(sonos.room("lounge").volume).isEqualTo(40);
    }

    @Test
    void aStopJustAfterTheSpeakersServiceRestartedIsCarriedOut() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.restart();

        engine.stopSleep(USER);
        seconds(20);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aStopAfterTheWakeWasOverIsFinishedAfterARestart() {
        startWake(lounge(40, 40, 0));
        minutes(30);
        sonos.room("lounge").online = false;
        engine.stopWake(USER, ALARM);
        seconds(10);

        engine.shutdown();
        seconds(1);
        sonos.room("lounge").online = true;
        engine = engine();
        engine.resume();
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aStopPressedHoursAgoIsNotCarriedOut() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.room("lounge").online = false;
        engine.stopSleep(USER);
        seconds(10);

        engine.shutdown();
        sim.run(Duration.ofHours(2));
        sonos.room("lounge").online = true;
        sonos.room("lounge").playback = "PLAYING";
        engine = engine();
        engine.resume();
        minutes(2);

        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aLampSetAfterAnOffThatWasNotAppliedIsLeftOn() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.fail("/off", FakeApi.Fault.STALE, 1);
        hue.after = line -> {
            if (line.endsWith("/off")) {
                // As at a switch: the fade is cancelled, and the lamp set.
                hue.endRamp(LAMPS, "cancelled", "external-change");
                hue.groups.get(LAMPS).brightness = java.math.BigDecimal.valueOf(90);
            }
        };

        engine.stopSleep(USER);
        seconds(20);

        assertThat(hue.groups.get(LAMPS).on).isTrue();
        assertThat(hue.sent).filteredOn(line -> line.endsWith("/off")).hasSize(1);
    }

    @Test
    void anEndWhoseFavouriteCannotBeReadYetLooksAgain() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        sonos.room("lounge").favourite = null;
        minutes(30);
        assertThat(applied("pause")).isEmpty();

        sonos.room("lounge").favourite = "radio_one";
        minutes(1);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aLightSwitchedOffWhileLiminalWasAwayIsNotFadedAgain() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(1);
        engine.shutdown();
        hue.groups.get(LAMPS).on = false;
        hue.ramps.clear();
        hue.restart();
        engine = engine();
        engine.resume();

        minutes(30);

        assertThat(hue.groups.get(LAMPS).on).isFalse();
    }

    @Test
    void aLightChangedWhileLiminalWasAwayGetsNoLateEnd() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(1);
        engine.shutdown();
        hue.ramps.clear();
        sim.run(Duration.ofMinutes(25));
        hue.groups.get(LAMPS).brightness = java.math.BigDecimal.valueOf(80);
        hue.restart();
        engine = engine();
        engine.resume();

        minutes(10);

        assertThat(hue.groups.get(LAMPS).brightness).isEqualByComparingTo("80");
    }

    @Test
    void aSleepOverAlreadyLeavesNoRoomToPause() {
        startSleep(sleep(BOTH, List.of()));
        minutes(31);
        sonos.playing("radio_one", 30, "lounge", "bed1");

        startWake(wake(List.of("bed1"), List.of(), 40, 40, 0));
        minutes(2);

        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void theRoomsLeftOverAreWaitedForWhileTheWakeIsStarting() {
        startSleep(sleep(BOTH, List.of()));
        minutes(1);
        sonos.fail("/bed1/favourites/radio_one", FakeApi.Fault.OFFLINE, 12);

        startWake(wake(List.of("bed1"), List.of(), 40, 40, 0));
        minutes(8);

        assertThat(applied("pause")).contains("pause lounge");
        assertThat(alerts).doesNotContain("Could not stop");
    }

    @Test
    void aRoomLeftOverThatCannotBePausedIsTold() {
        startSleep(sleep(BOTH, List.of()));
        minutes(1);
        sonos.fail("/bed1/favourites/radio_one", FakeApi.Fault.OFFLINE, 1000);

        startWake(wake(List.of("bed1"), List.of(), 40, 40, 0));
        minutes(15);

        assertThat(alerts).contains("Could not stop");
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void theEndOfTheFadeIsJudgedByWhatTheServiceSaysNow() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.stick();

        minutes(35);

        assertThat(news).contains("ended SLEEP");
    }

    @Test
    void aSleepWhoseMusicIsSlowToStartStillFades() {
        sonos.slow("/favourites/radio_one", 25);
        startSleep(sleep(ONE, List.of()));

        minutes(1);

        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE);
        assertThat(sonos.ramps.get(LOUNGE).endAt()).isBetween(NOW.plusSeconds(1800), NOW.plusSeconds(1830));
    }

    @Test
    void aDeadCoordinatorDoesNotSilenceTheOtherRoom() {
        sonos.group("lounge", "bed1");
        sonos.room("lounge").online = false;

        startWake(wake(List.of("bed1"), List.of(), 40, 40, 0));
        minutes(2);

        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
        assertThat(alerts).doesNotContain("Wake-up failed");
    }

    @Test
    void aWakeWithNothingToPlayOrLightIsOver() {
        startWake(wake(List.of(), List.of(), 10, 40, 20));

        seconds(5);

        assertThat(news).containsExactly("started WAKE", "ended WAKE");
    }

    @Test
    void aFiringAgainCancelsTheOneStillBeingRead() {
        List<Boolean> down = new java.util.concurrent.CopyOnWriteArrayList<>(List.of(true));
        WakeRuns runs = new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> {
                if (!down.isEmpty()) {
                    throw new IllegalStateException("database down");
                }
                return java.util.Optional.of(new WakePlan(USER, alarmId, firedAt, ONE, "radio_one", List.of(),
                    new WakePlan.Levels(40, 40, 0)));
            });
        runs.fire(ALARM, USER, NOW);
        seconds(10);
        runs.fire(ALARM, USER, NOW.plusSeconds(10));
        down.clear();

        seconds(30);

        assertThat(store.saved).containsOnlyKeys("wake-7-" + (EPOCH_SECOND + 10));
    }

    @Test
    void sessionsEndedThirtyDaysAgoAreDeletedAtStartUp() {
        startSleep(sleep(ONE, List.of()));
        minutes(40);
        engine.shutdown();
        sim.run(Duration.ofDays(31));
        engine = engine();

        engine.resume();
        seconds(1);

        assertThat(store.saved).isEmpty();
    }

    @Test
    void nothingStartsAfterAShutdown() {
        engine.shutdown();
        wakes.put(ALARM, lounge(40, 40, 0));

        assertThat(engine.startSleep(sleep())).isEmpty();
        startWake(wake());
        wakeRuns().fire(ALARM, USER, NOW);
        minutes(1);

        assertThat(sonos.sent).isEmpty();
        assertThat(store.saved).isEmpty();
    }

    @Test
    void anEndIsNotSavedByAShutdown() {
        List<Runnable> later = new ArrayList<>();
        SessionPorts deferred = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(),
            ports.nanos(), ports.pause(), (name, work) -> later.add(work));
        SessionPlan plan = sleep();
        SessionId id = SessionId.sleep(USER, NOW);
        Session session = new Session(id, plan, Records.of(id, plan, NOW, NOW),
            new SessionContext(deferred, (userId, title, body) -> { }, null, store));
        session.change(now -> now.enlist(1));
        session.save();

        session.abandon();
        session.partEnded();
        later.forEach(Runnable::run);

        assertThat(store.get(id.key()).getEndedAt()).isNull();
    }

    @Test
    void aWakeIsMissedOnlyOnceItsSavedDeadlineHasPassed() {
        sonos.room("lounge").online = false;
        WakePlan plan = lounge(40, 40, 0);
        engine.startWake(plan, NOW.plus(Duration.ofMinutes(20)));
        seconds(10);
        engine.shutdown();
        sim.run(Duration.ofMinutes(12));
        sonos.room("lounge").online = true;
        engine = engine();
        engine.resume();

        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).doesNotContain("Alarm missed");
    }
}
