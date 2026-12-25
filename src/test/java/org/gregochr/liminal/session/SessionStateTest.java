package org.gregochr.liminal.session;

import org.junit.jupiter.params.provider.ValueSource;
import org.gregochr.liminal.model.SavedSession;
import org.gregochr.liminal.homecontrol.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        SessionPorts ports = new SessionPorts(null, null, null, new MutableClock(), () -> 0, null,
            (name, work) -> { });
        SessionPlan plan = EngineFixture.sleep();
        SessionId id = SessionId.sleep(EngineFixture.USER, END);
        Session session = new Session(id, plan, Records.of(id, plan, END, END),
            new SessionContext(ports, (userId, title, body) -> { }, null, new MemoryStore()));
        session.change(now -> now.enlist(2));
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        // The stop is half made when a part ends; it is made again over what the part left.
        Thread stopping = Thread.ofPlatform().start(() -> session.change(now -> {
            inside.countDown();
            awaitUninterruptibly(go);
            return now.stop();
        }));
        assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

        session.partEnded();
        go.countDown();
        stopping.join();

        assertThat(session.state().stopped()).isTrue();
        assertThat(session.state().parts()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void whatIsAskedToBeQuietAgainIsNoLongerKnownToBeSo(boolean stopping) {
        SessionPorts ports = new SessionPorts(null, null, null, new MutableClock(), () -> 0, null,
            (name, work) -> { });
        SessionPlan plan = EngineFixture.sleep();
        SessionId id = SessionId.sleep(EngineFixture.USER, END);
        Session session = new Session(id, plan, Records.of(id, plan, END, END),
            new SessionContext(ports, (userId, title, body) -> { }, null, new MemoryStore()));
        session.keep(SavedSession::getLanded, SavedSession::setLanded, LOUNGE, true);
        Map<String, Stops.Reason> again = Map.of(LOUNGE, new Stops.Reason(Stopping.Mode.LIVE, null));

        if (stopping) {
            session.stop(again);
        } else {
            session.ask(again);
        }

        assertThat(session.saved(SavedSession::getLanded)).isEmpty();
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aStopAskedForWhileOneIsWorkingIsTriedOnceMore() {
        Map<String, Stops.Reason> lounge = Map.of(LOUNGE, new Stops.Reason(Stopping.Mode.LIVE, null));
        SessionState first = started().ask(lounge);
        SessionState second = first.with(first.stops().trying(LOUNGE)).ask(lounge);

        // One thread is counted for it, however often it is asked.
        assertThat(second.parts()).isEqualTo(first.parts());
        assertThat(second.stops().done(LOUNGE).working()).containsKey(LOUNGE);
        assertThat(second.stops().trying(LOUNGE).done(LOUNGE).working()).isEmpty();
    }
}
