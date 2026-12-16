package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class SonosEventReplayGuardTest {

    private static final String GROUP = "group-1";
    private static final String NS = "playback";

    private SonosEventReplayGuard guard;

    @BeforeEach
    void setUp() {
        guard = new SonosEventReplayGuard();
    }

    @Test
    void acceptsIncreasingSequenceIds() {
        assertThat(guard.isFresh(GROUP, NS, "1")).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "2")).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "100")).isTrue();
    }

    @Test
    void rejectsAReplayOfTheSameEvent() {
        // The actual attack. These events drive recovery: SonosEventService restarts playback
        // on an unexpected pause, so replaying a captured "paused" event is a way to make a
        // speaker start playing — through the one unauthenticated POST in the application.
        assertThat(guard.isFresh(GROUP, NS, "42")).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "42")).isFalse();
        assertThat(guard.isFresh(GROUP, NS, "42")).isFalse();
    }

    @Test
    void rejectsAnOlderSequenceId() {
        guard.isFresh(GROUP, NS, "100");

        assertThat(guard.isFresh(GROUP, NS, "99")).isFalse();
        assertThat(guard.isFresh(GROUP, NS, "1")).isFalse();
    }

    @Test
    void sequencesAreTrackedPerGroupAndNamespace() {
        // Sonos numbers sequences independently per subscription. A single global counter
        // would let one group's events suppress another's.
        assertThat(guard.isFresh("group-1", "playback", "50")).isTrue();
        assertThat(guard.isFresh("group-2", "playback", "1")).isTrue();
        assertThat(guard.isFresh("group-1", "groupVolume", "1")).isTrue();

        // ...and each keeps its own high-water mark.
        assertThat(guard.isFresh("group-2", "playback", "1")).isFalse();
    }

    @Test
    void allowsEventsWithNoSequenceIdRatherThanLosingTheRecoveryPath() {
        // Sonos owns this header. Refusing events because of an unexpected format would turn
        // a Sonos-side change into silent loss of restart-on-drop, which is worse than the
        // replay risk it guards. Logged so the degradation is visible.
        assertThat(guard.isFresh(GROUP, NS, null)).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "")).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "   ")).isTrue();
        assertThat(guard.isFresh(GROUP, NS, "not-a-number")).isTrue();
    }

    @Test
    void aNonNumericIdDoesNotPoisonTheHighWaterMark() {
        guard.isFresh(GROUP, NS, "100");
        guard.isFresh(GROUP, NS, "garbage");

        assertThat(guard.isFresh(GROUP, NS, "100"))
                .as("the mark must survive an unparseable event")
                .isFalse();
        assertThat(guard.isFresh(GROUP, NS, "101")).isTrue();
    }

    @Test
    void concurrentReplaysOfTheSameEventAdmitExactlyOne() throws Exception {
        // A read-then-write check would let two simultaneous replays both pass.
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> racers = IntStream.range(0, 8)
                    .<Callable<Boolean>>mapToObj(i -> () -> guard.isFresh(GROUP, NS, "777"))
                    .toList();

            long accepted = pool.invokeAll(racers).stream()
                    .map(SonosEventReplayGuardTest::get)
                    .filter(Boolean::booleanValue)
                    .count();

            assertThat(accepted).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private static Boolean get(Future<Boolean> f) {
        try {
            return f.get();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
