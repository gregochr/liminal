package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The one way anything that changes a room goes, and what an answer that never came is taken for. */
class CallsTest extends Bench {

    private static final String LOUNGE_MUSIC = "sonos:lounge";

    private final Reads reads = new Reads();

    private final AtomicReference<Reply> reply = new AtomicReference<>();

    private final AtomicInteger sent = new AtomicInteger();

    private Session session;

    @BeforeEach
    void aSession() {
        session = sleeper();
        reads.put(LOUNGE, at(room("PLAYING", "radio_one", 10, List.of("lounge"))));
    }

    private void send(Set<String> whats, Runnable onTheWire, CommandResult answer) {
        sim.spawn("send", () -> reply.set(new Calls(session).send(whats, LOUNGE_MUSIC, reads, LOUNGE, () -> {
            sent.incrementAndGet();
            onTheWire.run();
            return answer;
        })));
        sim.runNow();
    }

    private void unknown(Runnable onTheWire) {
        send(Set.of(LOUNGE_MUSIC), onTheWire, new CommandResult.Unknown("no-answer", "command-1"));
    }

    @ParameterizedTest
    @CsvSource({"succeeded, DONE", "failed, FAILED"})
    void anAnswerThatNeverCameIsSettledByWhatBecameOfTheCommand(String status, Reply.Outcome expected) {
        reads.lookup = ended(status, null, null);

        unknown(() -> { });

        assertThat(reply.get().outcome()).isEqualTo(expected);
    }

    @Test
    void aCommandThatCannotBeAskedAboutInTimeLeavesItUnsure() {
        reads.lookup = new CommandLookup.Unavailable();

        unknown(() -> { });
        sim.run(Duration.ofMinutes(10));

        assertThat(reply.get()).isEqualTo(Reply.UNSURE);
    }

    @Test
    void aSessionHaltedWhileItSettlesHasEnded() {
        reads.lookup = new CommandLookup.Unavailable();
        unknown(() -> { });

        session.halt().stop();
        sim.run(Duration.ofMinutes(10));

        assertThat(reply.get()).isEqualTo(Reply.ENDED);
    }

    @Test
    void aSessionThatMayNoLongerActOnceSettledHasEnded() {
        reads.lookup = new CommandLookup.Unavailable();
        unknown(() -> { });

        session.change(SessionState::stop);
        reads.lookup = ended("succeeded", null, null);
        sim.run(Duration.ofMinutes(10));

        assertThat(reply.get()).isEqualTo(Reply.ENDED);
    }

    @Test
    void aSessionStoppedWhileTheCallWasOutHasEndedWhateverTheAnswer() {
        send(Set.of(LOUNGE_MUSIC), () -> session.change(SessionState::stop), new CommandResult.Done("c"));

        assertThat(reply.get()).isEqualTo(Reply.ENDED);
        assertThat(sent).hasValue(1);
    }

    @Test
    void aCallNamingARoomThatIsNotTheSessionsIsNotSent() {
        send(Set.of(LOUNGE_MUSIC, "sonos:study"), () -> { }, new CommandResult.Done("c"));

        assertThat(reply.get()).isEqualTo(Reply.ENDED);
        assertThat(sent).hasValue(0);
    }

    @ParameterizedTest
    @CsvSource({"superseded, true", "stale, false"})
    void anEndIsSettledByADoneOrASupersededReply(String reason, boolean settles) {
        assertThat(Reply.failed(reason).settlesAnEnd()).isEqualTo(settles);
        assertThat(Reply.done("c").settlesAnEnd()).isTrue();
    }

    @Test
    void aCallWaitsForAnOlderSessionsCallOnTheSameRoom() {
        Session older = sleeper();
        session.predecessors().add(older);
        StopSignal returns = new StopSignal();
        older.change(now -> now.calling(Set.of(LOUNGE_MUSIC), returns));
        List<String> done = new ArrayList<>();

        send(Set.of(LOUNGE_MUSIC), () -> done.add("sent"), new CommandResult.Done("c"));
        assertThat(done).isEmpty();
        returns.stop();
        sim.runNow();

        assertThat(done).containsExactly("sent");
    }

    @Test
    void aCallThatMayNotBeMadeLeavesNothingMarkedAsOut() {
        session.change(SessionState::drop);

        sim.spawn("stop", () -> new Calls(session).stopping(LOUNGE_MUSIC, () -> new CommandResult.Done("c")));
        sim.runNow();

        assertThat(session.state().calls(LOUNGE_MUSIC)).isEmpty();
    }

    @Test
    void anOlderCallThatHasHadTheWholeHandoverIsNotWaitedForAgain() {
        Session older = sleeper();
        older.change(now -> now.calling(Set.of(LOUNGE_MUSIC), new StopSignal()));
        session.predecessors().add(older);
        List<Long> took = new ArrayList<>();
        sim.spawn("hand over", () -> {
            for (int time = 0; time < 2; time++) {
                var before = sim.clock.instant();
                new Calls(session).handOver(Set.of(LOUNGE_MUSIC));
                took.add(Duration.between(before, sim.clock.instant()).toSeconds());
            }
        });
        sim.run(Duration.ofMinutes(5));

        assertThat(took.get(0)).isPositive();
        assertThat(took.get(1)).isZero();
    }

    @Test
    void theLatestSessionThatLeftARoomBehindIsTheOneWaitedFor() {
        Session first = sleeper();
        Session second = sleeper();

        Stops stops = Stops.NONE
            .asked(java.util.Map.of("sonos:lounge", new Stops.Reason(Stopping.Mode.LEFTOVER, first)))
            .asked(java.util.Map.of("sonos:lounge", new Stops.Reason(Stopping.Mode.LEFTOVER, second)));

        assertThat(stops.working().get("sonos:lounge").newer()).isSameAs(second);
    }
}
