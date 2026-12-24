package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The one changing value of a session: every order of its changes comes to the same. */
class SessionStateTest {

    private static final Instant END = Instant.EPOCH.plusSeconds(1);

    private static final String LOUNGE = SessionState.music("lounge");

    private static final List<UnaryOperator<SessionState>> CHANGES = List.of(SessionState::stop, SessionState::drop,
        state -> state.partEnded(END), state -> state.take(List.of("lounge"), List.of()));

    private static SessionState started() {
        return SessionState.of(List.of("lounge", "bed1"), List.of("rooms/lamps")).enlist(1);
    }

    static Stream<List<Integer>> orders() {
        List<List<Integer>> orders = new ArrayList<>();
        permute(new ArrayList<>(), orders);
        return orders.stream();
    }

    private static void permute(List<Integer> chosen, List<List<Integer>> into) {
        if (chosen.size() == CHANGES.size()) {
            into.add(List.copyOf(chosen));
            return;
        }
        for (int next = 0; next < CHANGES.size(); next++) {
            if (!chosen.contains(next)) {
                chosen.add(next);
                permute(chosen, into);
                chosen.remove(chosen.size() - 1);
            }
        }
    }

    @ParameterizedTest
    @MethodSource("orders")
    void everyOrderOfChangesComesToTheSame(List<Integer> order) {
        SessionState state = started();
        for (int change : order) {
            state = CHANGES.get(change).apply(state);
        }

        assertThat(state.stopped()).isTrue();
        assertThat(state.dropped()).isTrue();
        assertThat(state.running()).isFalse();
        assertThat(state.endedAt()).isEqualTo(END);
        assertThat(state.rooms()).containsExactly("bed1");
    }

    @Test
    void aStoppedOrDroppedSessionOrATakenRoomMayNotBeActedOn() {
        assertThat(started().mayAct(LOUNGE)).isTrue();
        assertThat(started().stop().mayAct(LOUNGE)).isFalse();
        assertThat(started().drop().mayAct(LOUNGE)).isFalse();
        assertThat(started().take(List.of("lounge"), List.of()).mayAct(LOUNGE)).isFalse();
        assertThat(started().take(List.of(), List.of("rooms/lamps")).mayAct(SessionState.light("rooms/lamps")))
            .isFalse();
        // A room and a light group may share a path.
        assertThat(started().mayAct(SessionState.light("rooms/lounge"))).isFalse();
    }

    @Test
    void anEndingIsNeverSeenWithoutItsTime() {
        SessionState two = started().enlist(1);

        assertThat(two.partEnded(END).endedAt()).isNull();
        assertThat(two.partEnded(END).partEnded(END).endedAt()).isEqualTo(END);
    }

    @Test
    void changesMadeAtOnceAreBothKept() throws Exception {
        for (int round = 0; round < 200; round++) {
            AtomicReference<SessionState> state = new AtomicReference<>(started().enlist(1));
            CyclicBarrier together = new CyclicBarrier(2);
            List<Thread> threads = Stream.<UnaryOperator<SessionState>>of(SessionState::stop,
                current -> current.partEnded(END)).map(change -> Thread.ofPlatform().start(() -> {
                    try {
                        together.await();
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                    state.getAndUpdate(change);
                })).toList();
            for (Thread thread : threads) {
                thread.join();
            }
            assertThat(state.get().stopped()).isTrue();
            assertThat(state.get().parts()).isEqualTo(1);
        }
    }

    @Test
    void aStopAskedForWhileOneIsWorkingIsTriedOnceMore() {
        SessionState first = started().stopAsked(LOUNGE);
        SessionState second = first.stopTrying(LOUNGE).stopAsked(LOUNGE);

        assertThat(second.stopDone(LOUNGE).stopping()).contains(LOUNGE);
        assertThat(second.stopTrying(LOUNGE).stopDone(LOUNGE).stopping()).isEmpty();
    }
}
