package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** Small rules of the engine's parts that mutation testing found nothing to hold in place. */
class UnitSurvivorsTest extends Bench {

    private static final String ROOM = "sonos:lounge";

    @Test
    void workAddedWhileAThreadIsOnTheQueueGetsNoSecondThread() {
        List<Runnable> threads = new ArrayList<>();
        Outbox outbox = new Outbox((name, work) -> threads.add(work), "saves");
        List<String> done = new ArrayList<>();
        outbox.add(() -> {
            done.add("first");
            outbox.add(() -> done.add("second"));
        });

        threads.get(0).run();

        assertThat(threads).hasSize(1);
        assertThat(done).containsExactly("first", "second");
    }

    @Test
    void workThatGetsNoThreadIsSaidSo() {
        Outbox outbox = new Outbox((name, work) -> {
            throw new IllegalStateException("no threads");
        }, "saves");

        assertThat(outbox.add(() -> { })).isFalse();
    }

    @Test
    void aStopOnTopOfARoomLeftBehindStillKnowsWhomItWasLeftTo() {
        Session newer = sleeper();

        Stops stops = Stops.NONE.asked(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LEFTOVER, newer)))
            .asked(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LIVE, null)));

        assertThat(stops.again().get(ROOM).newer()).isSameAs(newer);
    }

    @Test
    void aRoomLeftBehindAgainIsLeftToTheNewestSession() {
        Session first = sleeper();
        Session second = waker(wake());

        Stops stops = Stops.NONE.asked(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LEFTOVER, first)))
            .asked(Map.of(ROOM, new Stops.Reason(Stopping.Mode.LEFTOVER, second)));

        assertThat(stops.again().get(ROOM).newer()).isSameAs(second);
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void aRoomSoundsOnlyIfItAndItsCoordinatorAreOnline(boolean roomOnline, boolean coordinatorOnline) {
        List<String> group = List.of("bed1", "lounge");
        ServiceState state = new ServiceState(Map.of("rooms/bed1", at(member(coordinatorOnline, group)),
            "rooms/lounge", at(member(roomOnline, group))));

        assertThat(Rooms.doing(state, "lounge", "radio_one")).isEqualTo(Rooms.Doing.OFFLINE);
    }

    private static Reported member(boolean online, List<String> group) {
        return new Reported(online, false, "PLAYING", group, group.get(0),
            "radio_one", 20, false, false, null, null, null);
    }

    @Test
    void anOfflineRoomsVolumeIsNotKeptAsSeen() {
        Session session = sleeper();
        Optional<ResourceState> offline = Optional.of(at(member(false, List.of("lounge"))));

        Kept.rooms(session, List.of("lounge"), path -> offline);

        assertThat(session.note(ROOM).level()).isNull();
    }

    @Test
    void aSessionWithNoRoomLeftHasNothingOfItsMusicToTell() {
        Session session = sleeper();
        session.change(now -> now.take(List.of("lounge", "bed1"), List.of()));

        assertThat(session.alertMusic("Wake-up failed", "no")).isFalse();
    }

    @Test
    void theScreensHearOfAStopGivenUpAndOfOneThatHasSinceLanded() {
        SessionObserver screens = mock(SessionObserver.class);
        Session session = new Session(SessionId.sleep(USER, NOW), sleep(),
            Records.of(SessionId.sleep(USER, NOW), sleep(), NOW, NOW.plusSeconds(600)),
            new SessionContext(ports, (userId, title, body) -> alerts.add(title), screens, store));

        session.couldNotStop("LIVE", "the music", ROOM);
        seconds(1);
        verify(screens).progress(session.view());
        session.quietened(ROOM);
        seconds(1);

        verify(screens, times(2)).progress(session.view());
    }

    @Test
    void aDroppedSessionIsSaidToBeCancelled() {
        Session session = sleeper();

        session.drop();

        assertThat(session.kept()).isCompletedWithValue(Fired.CANCELLED);
    }

    @Test
    void aSessionLeftByAShutdownIsNotSaidToBeAnything() {
        Session session = sleeper();

        session.abandon();

        assertThat(session.kept()).isNotDone();
    }

    @Test
    void onlyTheCallsOnTheWireForATargetAreItsCalls() {
        Session session = sleeper();
        session.change(now -> now.calling(Set.of("sonos:bed1"), new StopSignal()));
        SessionState state = session.state();

        assertThat(state.calls(ROOM)).isEmpty();
    }
}
