package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What is taken up after a restart, and what a stop pressed meanwhile does to it. */
class TakingUpSurvivorsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private void restartAfter(Duration away) {
        engine.shutdown();
        sim.run(away);
        engine = engine();
        engine.resume();
    }

    private SavedSession sleeper(List<String> rooms, List<String> groups) {
        SavedSession record = Records.of(SessionId.sleep(USER, NOW), sleep(rooms, groups), NOW, NOW.plusSeconds(600));
        store.saved.put(record.getSessionKey(), record);
        return record;
    }

    @Test
    void aSleepTakenUpPastItsDeadlineSaysAtOnceThatItsLightsDidNotStart() {
        hue.fail("/ramp", FakeApi.Fault.OFFLINE, 10_000);
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(9);

        restartAfter(Duration.ofMinutes(6));
        seconds(40);

        assertThat(alerts).containsExactly("Lights did not start");
    }

    @Test
    void aWakeThatHadRungKeepsItsDeadlineForItsLights() {
        hue.fail("/ramp", FakeApi.Fault.OFFLINE, 10_000);
        startWake(wake());
        minutes(9);

        restartAfter(Duration.ofMinutes(2));
        seconds(40);

        assertThat(alerts).contains("Lights did not start");
    }

    @Test
    void aSessionStartedWhileTheSavedOnesCannotBeReadIsNotTakenUpOverItself() {
        store.failures = 1;
        engine.resume();
        startSleep(sleep(ONE, List.of()));

        seconds(30);

        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNull();
    }

    @Test
    void aSavedSessionWithNothingLeftIsNotSaidToHaveBeenMissed() {
        SavedSession record = Records.of(SessionId.wake(ALARM, NOW), wake(), NOW, NOW.plusSeconds(600));
        record.setRooms("");
        record.setLights("");
        store.saved.put(record.getSessionKey(), record);
        sim.run(Duration.ofMinutes(30));

        engine.resume();
        seconds(10);

        assertThat(alerts).isEmpty();
        assertThat(store.get(WAKE_KEY).getEndedAt()).isNotNull();
    }

    @Test
    void aStopPressedBeforeAnEndedSleepWasReadLeavesItsLightsAlone() {
        SavedSession record = sleeper(ONE, List.of(LAMPS));
        record.setPlayed("lounge");
        record.setEndedAt(NOW.plusSeconds(5));
        sim.run(Duration.ofMinutes(1));

        engine.stopSleep(USER);
        engine.resume();
        seconds(30);

        assertThat(hue.sent).isEmpty();
        assertThat(store.get(SLEEP_KEY).isStopLights()).isFalse();
    }

    @Test
    void aStoppedSessionStillBeingQuietenedShowsAsStoppingAfterARestart() {
        SavedSession record = sleeper(ONE, List.of());
        record.setPlayed("lounge");
        record.setStoppedAt(NOW);
        sonos.playing("radio_one", 20, "lounge");
        sonos.fail("/pause", FakeApi.Fault.STALE, 1_000);
        sim.run(Duration.ofMinutes(1));

        engine.resume();
        seconds(10);

        assertThat(engine.shown(USER)).extracting(Shown::progress).containsExactly(Shown.Progress.STOPPING);
        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNull();
    }

    @Test
    void aRunningSleepShowsWhenItWillEnd() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(engine.shown(USER)).extracting(shown -> shown.view().endAt()).doesNotContainNull().hasSize(1);
    }

    @Test
    void aWakeOfLightsAloneShowsAsRunningNotAsStarting() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(1);

        assertThat(engine.shown(USER)).extracting(Shown::progress).containsExactly(Shown.Progress.RUNNING);
    }
}
