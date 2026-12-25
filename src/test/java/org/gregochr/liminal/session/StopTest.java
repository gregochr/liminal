package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.ObjIntConsumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Stop always wins: pressed at every point of a start, before and after each call, on a thread of its own. */
class StopTest extends EngineFixture {

    /*
     * One more than the calls each run makes, its stop's included: a stop is tried at every one of them, and a
     * point past the last would only run the same thing again. The first test here keeps these true.
     */
    private static final int SLEEP = 27;
    private static final int SLOW_SLEEP = 43;
    private static final int WAKE = 31;
    private static final int SLOW_WAKE = 43;
    private static final int SLOW_RAMP = 87;

    static IntStream sleeps() {
        return IntStream.range(1, SLEEP);
    }

    static IntStream slowSleeps() {
        return IntStream.range(1, SLOW_SLEEP);
    }

    static IntStream wakes() {
        return IntStream.range(1, WAKE);
    }

    static IntStream slowWakes() {
        return IntStream.range(1, SLOW_WAKE);
    }

    static IntStream slowRamps() {
        return IntStream.range(1, SLOW_RAMP);
    }

    private final AtomicInteger calls = new AtomicInteger();

    private int firedAt;

    private void at(int point, boolean beforeTheCall, Runnable stop) {
        Consumer<String> hook = line -> {
            if (calls.incrementAndGet() == point) {
                firedAt = point;
                stop.run();
                sim.runNow();
            }
        };
        if (beforeTheCall) {
            sonos.before = hook;
            hue.before = hook;
        } else {
            sonos.after = hook;
            hue.after = hook;
        }
    }

    private void silent() {
        assertThat(sonos.rooms.values()).noneMatch(room -> "PLAYING".equals(room.playback));
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
        assertThat(alerts).doesNotContain("Could not stop");
    }

    private void stopWithSlowRampsAt(int point) {
        sonos.slow("/ramp", 25);
        hue.slow("/ramp", 25);
        stopWakeAt(point, false, 0);
    }

    private void stopSleepAt(int point, boolean before, int playSeconds) {
        if (playSeconds > 0) {
            sonos.slow("/favourites/radio_one", playSeconds);
        }
        at(point, before, () -> engine.stopSleep(USER));
        startSleep(sleep());
        seconds(45);
        if (firedAt == 0) {
            engine.stopSleep(USER);
        }
        minutes(5);

        silent();
        assertThat(hue.groups.get(LAMPS).on).isFalse();
        assertThat(sim.alive()).isEmpty();
    }

    private void stopWakeAt(int point, boolean before, int playSeconds) {
        if (playSeconds > 0) {
            sonos.slow("/favourites/radio_one", playSeconds);
        }
        at(point, before, () -> engine.stopWake(USER, ALARM));
        startWake(wake());
        seconds(45);
        if (firedAt == 0) {
            engine.stopWake(USER, ALARM);
        }
        minutes(5);

        silent();
        assertThat(hue.groups.get(LAMPS).on).isTrue();
        assertThat(sim.alive()).isEmpty();
    }

    static Stream<Arguments> runs() {
        return Stream.of(
            arguments("sleep", SLEEP, (ObjIntConsumer<StopTest>) (test, point) -> test.stopSleepAt(point, true, 0)),
            arguments("slow sleep", SLOW_SLEEP,
                (ObjIntConsumer<StopTest>) (test, point) -> test.stopSleepAt(point, false, 25)),
            arguments("wake", WAKE, (ObjIntConsumer<StopTest>) (test, point) -> test.stopWakeAt(point, true, 0)),
            arguments("slow wake", SLOW_WAKE,
                (ObjIntConsumer<StopTest>) (test, point) -> test.stopWakeAt(point, false, 25)),
            arguments("slow ramp", SLOW_RAMP,
                (ObjIntConsumer<StopTest>) (test, point) -> test.stopWithSlowRampsAt(point)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("runs")
    void noRunMakesMoreCallsThanTheStopsAreTriedAt(String run, int bound, ObjIntConsumer<StopTest> scenario) {
        scenario.accept(this, Integer.MAX_VALUE);

        assertThat(calls.get()).isLessThan(bound);
    }

    @ParameterizedTest
    @MethodSource("sleeps")
    void stopBeforeAnyCallOfASleepLeavesSilenceAndDarkness(int point) {
        stopSleepAt(point, true, 0);
    }

    @ParameterizedTest
    @MethodSource("sleeps")
    void stopAfterAnyCallOfASleepLeavesSilenceAndDarkness(int point) {
        stopSleepAt(point, false, 0);
    }

    @ParameterizedTest
    @MethodSource("slowSleeps")
    void stopDuringASleepsSlowPlayLeavesSilence(int point) {
        stopSleepAt(point, false, 25);
    }

    @ParameterizedTest
    @MethodSource("wakes")
    void stopBeforeAnyCallOfAWakeLeavesSilence(int point) {
        stopWakeAt(point, true, 0);
    }

    @ParameterizedTest
    @MethodSource("wakes")
    void stopAfterAnyCallOfAWakeLeavesSilence(int point) {
        stopWakeAt(point, false, 0);
    }

    @ParameterizedTest
    @MethodSource("slowWakes")
    void stopDuringAWakesSlowPlayLeavesSilence(int point) {
        stopWakeAt(point, false, 25);
    }

    @ParameterizedTest
    @MethodSource("slowRamps")
    void stopWhileARampIsSlowToBeInstalledLeavesNoRamp(int point) {
        stopWithSlowRampsAt(point);
    }

    @Test
    void aStopThatCannotLandIsToldAfterSixtySeconds() {
        startSleep(sleep());
        seconds(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 100);
        hue.fail("/off", FakeApi.Fault.OFFLINE, 100);

        engine.stopSleep(USER);
        seconds(58);
        assertThat(alerts).isEmpty();
        seconds(5);

        assertThat(alerts).containsExactly("Could not stop", "Could not stop");
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aPauseIsRepeatedUntilItLands() {
        startSleep(sleep());
        seconds(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 4);

        engine.stopSleep(USER);
        seconds(20);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/pause")).hasSizeGreaterThanOrEqualTo(5);
        silent();
    }

    @Test
    void anOfflineRoomIsPausedAsSoonAsItIsBack() {
        startSleep(sleep());
        seconds(1);
        sonos.room("lounge").online = false;

        engine.stopSleep(USER);
        seconds(20);
        assertThat(applied("pause")).isEmpty();
        assertThat(alerts).isEmpty();
        sonos.room("lounge").online = true;
        seconds(3);

        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
        assertThat(alerts).isEmpty();
    }

    @Test
    void anOfflineRoomThatStaysAwayCouldNotBeStopped() {
        startSleep(sleep());
        seconds(1);
        sonos.room("lounge").online = false;

        engine.stopSleep(USER);
        seconds(70);

        assertThat(alerts).containsExactly("Could not stop");
    }

    @Test
    void aStopAfterTheWakeIsOverPausesOnlyWhatTheWakeLeftPlaying() {
        startWake(wake());
        minutes(30);

        engine.stopWake(USER, ALARM);
        seconds(5);

        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
        assertThat(hue.sent).noneMatch(line -> line.endsWith("/off"));
    }

    @Test
    void aStopAfterTheWakeIsOverLeavesOtherMusicAlone() {
        startWake(wake());
        minutes(30);
        sonos.playing("radio_two", 20, "lounge", "bed1");

        engine.stopWake(USER, ALARM);
        seconds(5);

        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aStopAnHourAfterTheWakeIsOverSendsNothing() {
        startWake(wake());
        minutes(21);
        minutes(60);

        engine.stopWake(USER, ALARM);
        seconds(5);

        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aStopOfASleepThatHasEndedSendsNothing() {
        startSleep(sleep());
        minutes(45);
        List<String> before = List.copyOf(sonos.sent);

        engine.stopSleep(USER);
        seconds(5);

        assertThat(sonos.sent).isEqualTo(before);
    }

    @Test
    void aStopOfSomebodyElsesSessionSendsNothing() {
        startSleep(sleep());
        seconds(1);

        engine.stopSleep(USER + 1);
        engine.stopWake(USER, ALARM);
        seconds(5);

        assertThat(sonos.sent).noneMatch(line -> line.endsWith("/pause"));
    }

    @Test
    void aShutdownSendsNothing() {
        startSleep(sleep());
        seconds(1);
        List<String> music = List.copyOf(sonos.sent);
        List<String> lights = List.copyOf(hue.sent);

        engine.shutdown();
        minutes(60);

        assertThat(sonos.sent).isEqualTo(music);
        assertThat(hue.sent).isEqualTo(lights);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aNewerSessionEndsAnOlderStopsRetries() {
        startSleep(sleep());
        seconds(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 100);
        engine.stopSleep(USER);
        seconds(5);

        startWake(wake());
        long pauses = sonos.sent.stream().filter(line -> line.endsWith("/pause")).count();
        minutes(2);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/pause")).hasSize((int) pauses);
    }
}
