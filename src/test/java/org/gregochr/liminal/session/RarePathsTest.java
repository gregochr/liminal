package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** What happens on the paths a session seldom takes: a database that fails, a restart, a handover of rooms alone. */
class RarePathsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    @Test
    void aWakeThatLosesItsRoomAndKeepsItsLightsCanStillBeStopped() {
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        minutes(1);
        startSleep(sleep(ONE, List.of()));
        seconds(10);
        hue.sent.clear();

        engine.stopWake(USER, ALARM);
        seconds(10);

        assertThat(hue.sent).contains("DELETE /v1/rooms/lamps/ramp");
    }

    @Test
    void savedSessionsThatCannotBeReadAreAskedForNowAndThenUntilAShutdown() {
        AtomicInteger reads = new AtomicInteger();
        store.before = reads::incrementAndGet;
        store.failures = 1_000;

        engine.resume();
        minutes(1);

        int beforeShutdown = reads.get();
        assertThat(beforeShutdown).isBetween(3, 6);
        engine.shutdown();
        seconds(30);
        int atShutdown = reads.get();
        assertThat(atShutdown).isBetween(beforeShutdown, beforeShutdown + 1);
        minutes(5);
        assertThat(reads).hasValue(atShutdown);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aSleepWhoseFirstSaveFailsOnceStillStarts() {
        store.failures = 1;

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void whatCouldNotBeSavedIsNotWrittenLongAfterAShutdown() {
        store.failures = 1_000;
        startSleep(sleep(ONE, List.of()));
        minutes(1);

        engine.shutdown();
        seconds(30);
        store.failures = 0;
        minutes(5);

        assertThat(store.saved).isEmpty();
    }

    @Test
    void aWakeThatNeverGotItsMusicGoingIsMissedAfterARestartPastItsDeadline() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 10_000);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(30);
        engine.shutdown();
        minutes(12);
        engine = engine();

        engine.resume();
        seconds(10);

        assertThat(alerts).contains("Alarm missed");
    }
}
