package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A liminal that restarts takes its fades up again from what the services show. */
class TakeUpTest extends EngineFixture {

    /** Runs a session, then replaces liminal with a new one that reads both snapshots. */
    private void restartLiminalDuring(SessionKind kind) {
        if (kind == SessionKind.SLEEP) {
            startSleep(sleep());
        } else {
            startWake(wake());
        }
        minutes(1);
        engine.shutdown();
        seconds(1);
        news.clear();
        engine = engine();
        engine.snapshot(ServiceKind.SONOS);
        engine.snapshot(ServiceKind.HUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void bothServicesFadesBecomeOneSession(SessionKind kind) {
        restartLiminalDuring(kind);
        seconds(6);

        assertThat(news).containsExactly("started " + kind);
        assertThat(engine.sessions(USER)).hasSize(1);
        assertThat(engine.sessions(USER).get(0).id())
            .isEqualTo(new SessionId(kind, kind == SessionKind.SLEEP ? USER : ALARM, EPOCH_SECOND));
        assertThat(sim.alive()).hasSize(2);
        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(1);
    }

    @Test
    void aTakenUpSleepCanBeStopped() {
        restartLiminalDuring(SessionKind.SLEEP);

        engine.stopSleep(USER);
        seconds(5);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
        assertThat(hue.groups.get(LAMPS).on).isFalse();
    }

    @Test
    void aTakenUpWakeCanBeStoppedWithItsLightsLeft() {
        restartLiminalDuring(SessionKind.WAKE);

        engine.stopWake(ALARM);
        seconds(5);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(hue.ramps).isEmpty();
        assertThat(hue.groups.get(LAMPS).on).isTrue();
    }

    @Test
    void aTakenUpFadeIsFollowedByTheOutcomeTable() {
        restartLiminalDuring(SessionKind.SLEEP);
        seconds(10);

        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(2);
        assertThat(sonos.ramps.get(LOUNGE).key).isEqualTo(SLEEP_KEY);
    }

    @Test
    void aRoomAddedBeforeTheRestartIsStillNotOneOfTheChosen() {
        startSleep(sleep());
        minutes(1);
        engine.shutdown();
        sonos.group("lounge", "bed1", "study");
        engine = engine();
        engine.snapshot(ServiceKind.SONOS);
        seconds(10);
        List<String> before = List.copyOf(sonos.sent);

        sonos.endRamp(LOUNGE, "failed", null);
        minutes(60);

        assertThat(sonos.sent).isEqualTo(before);
        assertThat(alerts).containsExactly("Fade ended early");
    }

    @Test
    void aSnapshotThatListsNoRoomsIsNotTheOneRead() {
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);
        engine.shutdown();
        engine = engine();
        news.clear();
        sonos.listed = false;
        engine.snapshot(ServiceKind.SONOS);
        sonos.listed = true;
        engine.snapshot(ServiceKind.SONOS);
        engine.snapshot(ServiceKind.SONOS);

        assertThat(news).containsExactly("started SLEEP");
    }

    @Test
    void onlyTheFirstSnapshotWithRoomsIsRead() {
        engine.snapshot(ServiceKind.SONOS);
        SessionEngine first = engine;
        startSleep(sleep());
        minutes(1);
        engine.shutdown();
        news.clear();

        first.snapshot(ServiceKind.SONOS);

        assertThat(news).isEmpty();
    }

    @Test
    void anotherClientsRampsAndUnknownUsersAreLeftAlone() {
        startSleep(sleep());
        minutes(1);
        engine.shutdown();
        sonos.ramps.get(LOUNGE).key = "cinelight-1-2";
        sleeps.clear();
        seconds(1);
        news.clear();
        engine = engine();

        engine.snapshot(ServiceKind.SONOS);
        engine.snapshot(ServiceKind.HUE);
        minutes(60);

        assertThat(news).isEmpty();
        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/pause")).isEmpty();
    }

    @Test
    void aWakeOfAnAlarmThatIsGoneIsLeftAlone() {
        startWake(wake());
        minutes(1);
        engine.shutdown();
        wakes.clear();
        news.clear();
        engine = engine();

        engine.snapshot(ServiceKind.SONOS);

        assertThat(news).isEmpty();
    }

    @Test
    void anOlderFadeDoesNotTakeARoomFromANewerSession() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        engine.shutdown();
        engine = engine();
        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        seconds(0);
        FakeRamp older = sonos.ramps.get(LOUNGE);
        news.clear();

        engine.snapshot(ServiceKind.SONOS);

        assertThat(older).isNotNull();
        assertThat(news).isEmpty();
    }

    @Test
    void aSessionStartedInThisRunIsNotTakenUpTwice() {
        startSleep(sleep());
        minutes(1);
        int threads = sim.alive().size();

        engine.snapshot(ServiceKind.SONOS);
        engine.snapshot(ServiceKind.HUE);

        assertThat(sim.alive()).hasSize(threads);
    }

    @Test
    void aMemberWithoutMembersIsItsOwnRoom() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        engine.shutdown();
        sonos.room("lounge").members = null;
        engine = engine();

        engine.snapshot(ServiceKind.SONOS);
        sonos.room("lounge").members = List.of("lounge");
        engine.stopSleep(USER);
        seconds(5);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(sonos.ramps).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ofTwoFadesInTheSameRoomsOnlyTheLaterOneIsTakenUp(boolean laterFirst) {
        String older = laterFirst ? "lounge" : "bed1";
        String later = laterFirst ? "bed1" : "lounge";
        startSleep(sleep(List.of(older), List.of()));
        minutes(1);
        engine.shutdown();
        engine = engine();
        WakePlan wake = new WakePlan(USER, ALARM, NOW.plusSeconds(60), List.of(later), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 20));
        startWake(wake);
        minutes(1);
        engine.shutdown();
        sleeps.put(USER, sleep(List.of("lounge", "bed1"), List.of()));
        wakes.put(ALARM, new WakePlan(USER, ALARM, wake.firedAt(), List.of("lounge", "bed1"), "radio_one",
            List.of(), wake.levels()));
        seconds(1);
        engine = engine();

        engine.snapshot(ServiceKind.SONOS);
        seconds(1);

        assertThat(engine.sessions(USER)).extracting(view -> view.id().kind()).containsExactly(SessionKind.WAKE);
    }

    @Test
    void aTakenUpSessionThatWasStoppedIsNotPutBackByTheOtherService() {
        startSleep(sleep());
        minutes(1);
        engine.shutdown();
        seconds(1);
        engine = engine();
        engine.snapshot(ServiceKind.SONOS);
        engine.stopSleep(USER);
        seconds(0);
        news.clear();

        engine.snapshot(ServiceKind.HUE);

        assertThat(news).isEmpty();
    }

    @Test
    void theFadeRunningIsNotPostedOverWhenAWakeIsResumed() {
        startWake(wake());
        minutes(5);
        sonos.ramps.get(LOUNGE).from = BigDecimal.TEN;
        engine.shutdown();
        sonos.room("lounge").volume = 20;
        sonos.room("bed1").volume = 20;
        engine = engine();

        startWake(wake());
        minutes(1);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(1);
        assertThat(hue.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(1);
        assertThat(applied("play")).hasSize(1);
    }
}
