package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A session is saved whole, and found again after a restart of liminal, of a service or of everything. */
class ResumeTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private void restartAfter(Duration away) {
        engine.shutdown();
        sim.run(away);
        engine = engine();
        engine.resume();
    }

    /** As after a power cut: the services have forgotten every fade and the speakers are silent. */
    private void powerCut(Duration away) {
        engine.shutdown();
        sonos.restart();
        hue.restart();
        sonos.rooms.values().forEach(room -> room.playback = "STOPPED");
        sim.run(away);
        engine = engine();
        engine.resume();
    }

    @Test
    void aSleepIsSavedWholeBeforeItsFirstCall() {
        sonos.before = line -> {
            if (line.startsWith("POST")) {
                SavedSession record = store.get(SLEEP_KEY);
                assertThat(record.getRooms()).isEqualTo("lounge,bed1");
                assertThat(record.getLights()).isEqualTo(LAMPS);
                assertThat(record.getFavourite()).isEqualTo("radio_one");
                assertThat(record.getCurve()).isEqualTo("logarithmic");
                assertThat(record.getMinutes()).isEqualTo(30);
                assertThat(record.getStartedAt()).isEqualTo(NOW);
                assertThat(record.getEndsAt()).isEqualTo(NOW.plusSeconds(1800));
                assertThat(record.getUserId()).isEqualTo(USER);
            }
        };

        startSleep(sleep());
        seconds(3);

        assertThat(applied("play")).hasSize(1);
        SavedSession record = store.get(SLEEP_KEY);
        assertThat(record.getMusicStartedAt()).isNotNull();
        assertThat(record.getPlayed().split(",")).containsExactlyInAnyOrder("lounge", "bed1");
    }

    @Test
    void aWakeIsSavedWholeAndItsEndMovesWithItsMusic() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 4);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(3);

        SavedSession record = store.get(WAKE_KEY);
        assertThat(record.getStartLevel()).isEqualTo(10);
        assertThat(record.getTargetLevel()).isEqualTo(40);
        assertThat(record.getRampMinutes()).isEqualTo(20);
        assertThat(record.getEndsAt()).isEqualTo(record.getMusicStartedAt().plusSeconds(1200));
        assertThat(record.getMusicStartedAt()).isAfter(NOW.plusSeconds(30));
    }

    @Test
    void stopWorksFromTheMomentOfTheRestartBeforeAnythingIsHeard() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        engine.shutdown();
        sonos.listed = false;
        engine = engine();
        engine.resume();

        sonos.listed = true;
        engine.stopSleep(USER);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(hue.done).contains("off " + LAMPS);
    }

    @Test
    void aStopIsStillHeardByARestartStraightAfterIt() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 3);
        engine.stopSleep(USER);
        seconds(1);

        restartAfter(Duration.ofSeconds(1));
        minutes(40);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(applied("ramp ")).hasSize(1);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aFadeStillRunningIsFollowedByItsKeyAndNotPostedAgain() {
        startSleep(sleep());
        minutes(1);

        restartAfter(Duration.ofMinutes(1));
        minutes(40);

        assertThat(applied("ramp ")).hasSize(1);
        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aSleepWhoseFadeAPowerCutTookPostsItAsItWouldStandNow() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        Instant began = sonos.ramps.get(LOUNGE).startAt;

        powerCut(Duration.ofMinutes(5));
        seconds(30);

        assertThat(sonos.ramps.get(LOUNGE).startAt).isEqualTo(began);
        assertThat(sonos.ramps.get(LOUNGE).durationMs).isEqualTo(1_800_000);
        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aWakeAPowerCutSilencedGoesBackToItsLoop() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);
        Instant first = sonos.ramps.get(LOUNGE).startAt;

        powerCut(Duration.ofMinutes(3));
        minutes(2);

        assertThat(applied("play")).hasSize(2);
        assertThat(sonos.ramps.get(LOUNGE).startAt).isEqualTo(first);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void aSleepThatEndedWithinTheHourGetsItsPauseAndLightsOff() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        engine.shutdown();
        sonos.restart();
        hue.restart();
        sim.run(Duration.ofMinutes(60));
        engine = engine();

        engine.resume();
        minutes(1);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(hue.done).contains("off " + LAMPS);
        assertThat(alerts).isEmpty();
    }

    @Test
    void anOlderSleepEndsWithAPushOnly() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        engine.shutdown();
        sim.run(Duration.ofMinutes(95));
        List<String> before = List.copyOf(sonos.sent);
        engine = engine();

        engine.resume();
        minutes(1);

        assertThat(alerts).containsExactly("Sleep timer ended");
        assertThat(sonos.sent).isEqualTo(before);
        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNotNull();
    }

    @Test
    void anOldWakeEndsWithAPush() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);
        engine.shutdown();
        sim.run(Duration.ofMinutes(45));
        engine = engine();

        engine.resume();
        minutes(1);

        assertThat(alerts).containsExactly("Wake-up ended");
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aShutdownSavesNothingSoThatTheSessionIsFoundAgain() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);

        engine.shutdown();
        minutes(1);

        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNull();
    }

    @Test
    void aDatabaseThatCannotBeReadAtStartUpIsReadLater() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.shutdown();
        seconds(1);
        engine = engine();
        store.failures = 2;

        engine.resume();
        assertThat(engine.sessions(USER)).isEmpty();
        minutes(1);

        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void aDatabaseThatCannotBeReadIsNotTriedAgainAfterAShutdown() {
        store.failures = 100;
        engine.resume();
        engine.shutdown();
        AtomicInteger reads = new AtomicInteger();
        store.before = reads::incrementAndGet;

        minutes(2);

        assertThat(reads).hasValue(0);
    }

    @Test
    void aSleepWaitsForItsSaveAndSaysSoIfItNeverComes() {
        store.failures = 10_000;

        startSleep(sleep(ONE, List.of()));
        seconds(70);
        assertThat(sonos.sent).isEmpty();
        assertThat(alerts).containsExactly("Sleep timer still trying");
        minutes(10);

        assertThat(sonos.sent).isEmpty();
        assertThat(alerts).containsExactly("Sleep timer still trying", "Sleep timer failed");
    }

    @Test
    void aSleepStartsOnceItsSaveComes() {
        store.failures = 2;

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aWakeStartsWithoutItsSaveAndSavesLater() {
        store.failures = 2;

        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(1);
        assertThat(applied("play")).hasSize(1);
        minutes(1);

        assertThat(store.get(WAKE_KEY)).isNotNull();
    }

    @Test
    void aWakeNotYetGoingHasAtLeastThreeMinutesWhenTakenUpLate() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1000);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(30);

        restartAfter(Duration.ofSeconds(540));
        seconds(120);
        assertThat(alerts).doesNotContain("Wake-up failed");
        minutes(2);

        assertThat(alerts).contains("Wake-up failed");
    }

    @Test
    void aRunningSessionSeesNothingOfSettingsChangedSinceItStarted() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);
        wakes.put(ALARM, wake(List.of("study"), List.of(), 50, 60, 5));

        restartAfter(Duration.ofSeconds(1));
        minutes(30);

        assertThat(sonos.sent).noneMatch(line -> line.contains("/study/"));
        assertThat(sonos.room("lounge").volume).isEqualTo(40);
    }

    @Test
    void anOlderSavedSessionTakesNoRoomFromANewerOne() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        SavedSession older = store.get(SLEEP_KEY).toBuilder().build();
        engine.startSleep(new SleepPlan(USER + 1, ONE, "radio_one", List.of(), 30, "logarithmic")).orElseThrow();
        minutes(1);
        String newer = sonos.ramps.get(LOUNGE).key;
        engine.shutdown();
        // As if the older one's end had never been written.
        store.saved.get(SLEEP_KEY).setEndedAt(null);
        store.saved.get(SLEEP_KEY).setRooms(older.getRooms());
        seconds(1);
        engine = engine();

        engine.resume();
        minutes(2);

        assertThat(newer).isNotEqualTo(SLEEP_KEY);
        assertThat(sonos.ramps.get(LOUNGE).key).isEqualTo(newer);
        assertThat(applied("ramp ")).hasSize(2);
    }

    @Test
    void takingUpTwiceMakesOneSession() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        restartAfter(Duration.ofSeconds(1));
        seconds(10);

        engine.resume();
        seconds(10);

        assertThat(sim.alive()).hasSize(1);
        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void oneSessionThatCannotBeTakenUpLosesNoOther() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.shutdown();
        SavedSession broken = store.get(SLEEP_KEY).toBuilder().sessionKey("sleep-9-1").ownerId(9)
            .startedAt(NOW.minusSeconds(60)).lights("not a light").build();
        store.saved.put(broken.getSessionKey(), broken);
        seconds(1);
        engine = engine();

        engine.resume();
        seconds(10);

        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void theMusicsStartIsSavedWhateverTheLightsDo() {
        hue.down = true;

        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        seconds(10);

        assertThat(store.get(WAKE_KEY).getMusicStartedAt()).isNotNull();
    }

    @Test
    void aSecondUnexplainedStopEndsTheWakeAfterAServiceRestartToo() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);
        sonos.restart();
        sonos.room("lounge").playback = "STOPPED";
        minutes(2);
        sonos.room("lounge").playback = "STOPPED";

        minutes(5);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted", "Wake-up music stopped");
    }
}
