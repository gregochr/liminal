package org.gregochr.liminal.session;

import org.gregochr.liminal.model.WakeRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WakeRunsTest extends EngineFixture {

    /** A store in memory, which keeps what a database would. */
    private static final class Kept implements WakeRunStore {

        private final List<WakeRun> runs = new ArrayList<>();
        private boolean broken;

        @Override
        public boolean begin(long alarmId, long userId, Instant firedAt, Instant deadline) {
            check();
            if (find(alarmId, firedAt) != null) {
                return false;
            }
            runs.add(WakeRun.builder().alarmId(alarmId).userId(userId).firedAt(firedAt).deadline(deadline)
                .phase(WakeRun.Phase.STARTING).build());
            return true;
        }

        @Override
        public void finish(long alarmId, Instant firedAt, WakeRun.Phase phase) {
            check();
            WakeRun run = find(alarmId, firedAt);
            if (run != null && run.getPhase() == WakeRun.Phase.STARTING) {
                run.setPhase(phase);
            }
        }

        @Override
        public void stop(long alarmId) {
            check();
            unfinished().stream().filter(run -> run.getAlarmId() == alarmId)
                .forEach(run -> run.setPhase(WakeRun.Phase.STOPPED));
        }

        @Override
        public List<WakeRun> unfinished() {
            return runs.stream().filter(run -> run.getPhase() == WakeRun.Phase.STARTING).toList();
        }

        private WakeRun find(long alarmId, Instant firedAt) {
            return runs.stream().filter(run -> run.getAlarmId() == alarmId && run.getFiredAt().equals(firedAt))
                .findFirst().orElse(null);
        }

        private void check() {
            if (broken) {
                throw new IllegalStateException("database down");
            }
        }
    }

    private final Kept store = new Kept();

    private WakeRuns runs;

    @BeforeEach
    void makeRuns() {
        runs = wakeRuns();
        wakes.put(ALARM, wake());
    }

    private WakeRuns wakeRuns() {
        SessionPlans plans = new SessionPlans() {
            @Override
            public java.util.Optional<SleepPlan> sleep(long userId) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<WakePlan> wake(long alarmId, Instant firedAt) {
                return java.util.Optional.ofNullable(wakes.get(alarmId));
            }
        };
        return new WakeRuns(store, plans, engine, (userId, title, body) -> alerts.add(title), sim.clock);
    }

    private WakeRun.Phase phase() {
        return store.runs.get(0).getPhase();
    }

    @Test
    void aFiringIsSavedBeforeAnythingIsSent() {
        List<Integer> saved = new ArrayList<>();
        sonos.before = line -> saved.add(store.runs.size());

        runs.fire(ALARM, USER, NOW);
        assertThat(store.runs).hasSize(1);
        assertThat(store.runs.get(0).getDeadline()).isEqualTo(NOW.plusSeconds(600));
        assertThat(phase()).isEqualTo(WakeRun.Phase.STARTING);
        minutes(1);

        assertThat(saved).isNotEmpty().containsOnly(1);
        assertThat(phase()).isEqualTo(WakeRun.Phase.RUNNING);
    }

    @Test
    void theSameFiringIsStartedOnce() {
        runs.fire(ALARM, USER, NOW);
        minutes(1);
        runs.fire(ALARM, USER, NOW);
        minutes(1);

        assertThat(news).containsExactly("started WAKE");
    }

    @Test
    void aFiringSleptThroughIsStartedWhileUnderTenMinutesOld() {
        minutes(9);
        runs.fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void anOlderOneIsReportedAsMissed() {
        minutes(10);
        runs.fire(ALARM, USER, NOW);
        minutes(1);

        assertThat(alerts).containsExactly("Alarm missed");
        assertThat(phase()).isEqualTo(WakeRun.Phase.MISSED);
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aWakeKilledBeforeThePlayIsStartedAfterTheRestart() {
        sonos.down = true;
        runs.fire(ALARM, USER, NOW);
        minutes(1);
        engine.shutdown();
        seconds(1);
        sonos.down = false;
        engine = engine();

        wakeRuns().resume();
        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(applied("ramp ")).hasSize(1);
        assertThat(phase()).isEqualTo(WakeRun.Phase.RUNNING);
    }

    @Test
    void aWakeKilledBetweenThePlayAndTheFadeIsNotPlayedAgain() {
        sonos.after = line -> {
            if (line.contains("favourites")) {
                engine.shutdown();
            }
        };
        runs.fire(ALARM, USER, NOW);
        minutes(1);
        assertThat(applied("ramp ")).isEmpty();
        sonos.after = line -> { };
        engine = engine();

        wakeRuns().resume();
        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(applied("ramp ")).hasSize(1);
    }

    @Test
    void aWakeFoundUnfinishedPastItsDeadlineIsReportedAsMissed() {
        sonos.down = true;
        hue.down = true;
        runs.fire(ALARM, USER, NOW);
        engine.shutdown();
        minutes(30);
        alerts.clear();
        engine = engine();

        wakeRuns().resume();

        assertThat(alerts).containsExactly("Alarm missed");
        assertThat(phase()).isEqualTo(WakeRun.Phase.MISSED);
    }

    @Test
    void stopMarksTheRunAndStopsTheSession() {
        sonos.slow("/favourites/radio_one", 25);
        runs.fire(ALARM, USER, NOW);
        seconds(3);

        runs.stop(ALARM);
        minutes(2);

        assertThat(phase()).isEqualTo(WakeRun.Phase.STOPPED);
        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(sonos.ramps).isEmpty();
    }

    @Test
    void aWakeThatANewerSessionEndsIsNotTakenUpAgain() {
        sonos.down = true;
        runs.fire(ALARM, USER, NOW);
        seconds(5);

        startSleep(sleep());

        assertThat(phase()).isEqualTo(WakeRun.Phase.SUPERSEDED);
    }

    @Test
    void aDatabaseThatFailsDoesNotKeepTheWakeFromStarting() {
        store.broken = true;

        runs.fire(ALARM, USER, NOW);
        minutes(1);
        runs.stop(ALARM);
        seconds(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(applied("pause")).isNotEmpty();
    }

    @Test
    void anAlarmWithNothingSetUpIsReported() {
        wakes.clear();

        runs.fire(ALARM, USER, NOW);

        assertThat(alerts).containsExactly("Alarm failed");
        assertThat(phase()).isEqualTo(WakeRun.Phase.FAILED);
    }

    @Test
    void oneRunThatCannotBeResumedDoesNotKeepTheOthersFromIt() {
        wakes.put(8L, new WakePlan(USER, 8, NOW, List.of("study"), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 5)));
        store.begin(ALARM, USER, NOW, NOW.plus(Duration.ofMinutes(10)));
        store.begin(8, USER, NOW, NOW.plus(Duration.ofMinutes(10)));
        SessionPlans plans = new SessionPlans() {
            @Override
            public java.util.Optional<SleepPlan> sleep(long userId) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<WakePlan> wake(long alarmId, Instant firedAt) {
                if (alarmId == ALARM) {
                    throw new IllegalStateException("broken settings");
                }
                return java.util.Optional.ofNullable(wakes.get(alarmId));
            }
        };

        new WakeRuns(store, plans, engine, (userId, title, body) -> alerts.add(title), sim.clock).resume();
        minutes(1);

        assertThat(applied("play")).containsExactly("play study [study] 10");
    }
}
