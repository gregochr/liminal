package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The bookkeeping under a session, each piece on its own. */
class UnitsTest extends Bench {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private static RampRequest ramp(long startsAfter, BigDecimal from) {
        return new RampRequest("key", "linear", from, BigDecimal.valueOf(40), null, null, 100_000,
            NOW.plusSeconds(startsAfter), false);
    }

    @ParameterizedTest
    @CsvSource({"0, 10", "50, 25", "99, 40"})
    void aRunningFadeHasGotAsFarAsItsTimeSays(long at, int level) {
        Note note = Note.NONE.posted(ramp(0, BigDecimal.TEN), "c", "e");

        assertThat(note.reached(NOW.plusSeconds(at))).isEqualTo(level);
    }

    @Test
    void aFadeNotRunningHasReachedNothing() {
        Note note = Note.NONE.posted(ramp(0, BigDecimal.TEN), "c", "e");

        assertThat(note.reached(NOW.plusSeconds(100))).isNull();
        assertThat(note.reached(NOW.minusSeconds(10))).isEqualTo(10);
        assertThat(note.ranOut(NOW.plusSeconds(99))).isFalse();
        assertThat(note.ranOut(NOW.plusSeconds(100))).isTrue();
        assertThat(Note.NONE.reached(NOW)).isNull();
        assertThat(Note.NONE.ranOut(NOW)).isFalse();
        assertThat(Note.NONE.posted(ramp(0, null), "c", "e").reached(NOW)).isNull();
    }

    @Test
    void aNewerFadeOfAnotherRoomIsTakenWithoutItsCommand() {
        Note note = Note.NONE.level(5).posted(ramp(10, BigDecimal.TEN), "c", "e");

        assertThat(note.carrying(ramp(20, BigDecimal.ONE))).isEqualTo(Note.NONE.level(5)
            .posted(ramp(20, BigDecimal.ONE), null, null));
        assertThat(note.carrying(ramp(10, BigDecimal.ONE))).isSameAs(note);
        assertThat(note.carrying(ramp(9, BigDecimal.ONE))).isSameAs(note);
    }

    @Test
    void whatIsWrittenOfARoomIsWhatIsReadBack() {
        Map<String, Note> notes = Map.of("sonos:lounge",
            new Note(1, 2, ramp(3, BigDecimal.TEN), "command", "epoch"), "hue:rooms/lamps", Note.NONE.level(4));

        assertThat(Note.read(Note.write(notes))).isEqualTo(notes);
        assertThat(Note.read("")).isEmpty();
        assertThat(Note.read(null)).isEmpty();
    }

    @Test
    void whatASessionMayActOnIsWhatItHasUntilStoppedOrDropped() {
        SessionState state = SessionState.of(BOTH, List.of("rooms/lamps")).enlist(1);

        assertThat(state.mayAct("sonos:lounge")).isTrue();
        assertThat(state.mayAct("hue:rooms/lamps")).isTrue();
        assertThat(state.mayAct("sonos:study")).isFalse();
        assertThat(state.stop().mayAct("sonos:lounge")).isFalse();
        assertThat(state.drop().mayAct("sonos:lounge")).isFalse();
        assertThat(state.live()).isTrue();
        assertThat(state.stop().live()).isFalse();
        assertThat(state.drop().live()).isFalse();
        assertThat(state.partEnded(NOW).live()).isFalse();
    }

    @Test
    void aSessionEndsWhenItsLastPartDoesAndThatTimeStays() {
        SessionState two = SessionState.of(BOTH, List.of()).enlist(2);

        assertThat(two.partEnded(NOW).endedAt()).isNull();
        SessionState over = two.partEnded(NOW).partEnded(NOW.plusSeconds(1));
        assertThat(over.endedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(over.partEnded(NOW.plusSeconds(9)).endedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(over.partEnded(NOW).parts()).isZero();
    }

    @Test
    void whatIsTakenIsNoLongerTheSessions() {
        SessionState state = SessionState.of(BOTH, List.of("a", "b")).take(List.of("bed1"), List.of("a"));

        assertThat(state.rooms()).containsExactly("lounge");
        assertThat(state.lights()).containsExactly("b");
    }

    @Test
    void workIsDoneInOrderOnOneThreadAndAFailureStopsNothing() {
        List<String> done = new java.util.ArrayList<>();
        AtomicInteger spawned = new AtomicInteger();
        Outbox outbox = new Outbox((name, work) -> {
            spawned.incrementAndGet();
            sim.spawn(name, work);
        }, "box");

        outbox.add(() -> done.add("first"));
        outbox.add(() -> {
            throw new IllegalStateException("no");
        });
        outbox.add(() -> done.add("third"));
        sim.runNow();
        assertThat(done).containsExactly("first", "third");
        assertThat(spawned).hasValue(1);
        outbox.add(() -> done.add("fourth"));
        sim.runNow();

        assertThat(spawned).hasValue(2);
        assertThat(done).containsExactly("first", "third", "fourth");
    }

    private final AtomicInteger writes = new AtomicInteger();

    private int failures;

    private Saver saver() {
        return new Saver(ports, "saver", () -> {
            if (writes.incrementAndGet() <= failures) {
                throw new IllegalStateException("down");
            }
        });
    }

    @Test
    void aSaveThatFailsIsTriedAgainAfterAWaitUntilItIsWritten() {
        failures = 2;

        saver().save();
        sim.runNow();
        assertThat(writes).hasValue(1);
        seconds(15);
        assertThat(writes).hasValue(2);
        seconds(60);

        assertThat(writes).hasValue(3);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void onceClosedNothingMoreIsQueuedAndWhatFailsIsNotTriedAgain() {
        failures = 100;
        Saver saver = saver();
        saver.save();
        sim.runNow();

        saver.close();
        seconds(60);
        saver.save();
        seconds(60);

        assertThat(writes).hasValue(1);
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"false, 0", "true, 0", "false, 2", "true, 2"})
    void theFirstSaveIsWaitedForUntilWrittenOrNoLongerWorthIt(boolean insist, int failing) {
        failures = failing;

        var done = saver().first(NOW.plusSeconds(100), insist, () -> { });
        sim.runNow();
        assertThat(done.stopped()).isEqualTo(failing == 0 || !insist);
        seconds(40);

        assertThat(done.stopped()).isTrue();
        assertThat(writes).hasValue(failing + 1);
    }

    @Test
    void aFirstSaveStillFailingAtItsDeadlineGoesOnBeingTried() {
        failures = 5;

        var done = saver().first(NOW.plusSeconds(30), true, () -> { });
        seconds(29);
        assertThat(done.stopped()).isFalse();
        seconds(120);

        assertThat(done.stopped()).isTrue();
        assertThat(writes).hasValue(6);
    }

    @ParameterizedTest
    @CsvSource({"other, pause, -1, true", "other, pause, 60, false", "other, volume, -1, false",
        "own, pause, -1, false"})
    void anotherClientsPauseSinceIsAPersons(String who, String command, long sinceAfter, boolean person) {
        sonos.playing("radio_one", 10, "lounge");
        seconds(5);
        var asked = sim.clock.instant();
        if ("own".equals(who)) {
            ports.sonos().pause("lounge");
        } else {
            sonos.other(LOUNGE, command, FakeApi.JSON.createObjectNode().put("volume", 1));
        }
        seconds(1);
        ServiceState state = ports.sonos().state().orElseThrow();
        assertThat(ports.sonos().commands("lounge").orElseThrow()).isNotEmpty();

        assertThat(Persons.since(ports.sonos(), state, List.of("lounge"), asked.plusSeconds(sinceAfter)))
            .isEqualTo(person);
    }

    @Test
    void aPersonsPauseOfTheCoordinatorCountsForARoomThatFollowsIt() {
        sonos.playing("radio_one", 10, "bed1", "lounge");
        seconds(5);
        var asked = sim.clock.instant();
        sonos.other("rooms/bed1", "pause", FakeApi.JSON.createObjectNode());
        seconds(1);
        ServiceState state = ports.sonos().state().orElseThrow();

        assertThat(Persons.since(ports.sonos(), state, List.of("lounge"), asked.minusSeconds(1))).isTrue();
    }

    // Calls

    private Calls calls(Session session) {
        return new Calls(session);
    }

    @Test
    void aWaitEndsFalseOnceTheSessionIsHalted() {
        Session session = sleeper();
        AtomicReference<Boolean> rested = new AtomicReference<>();
        sim.spawn("rest", () -> rested.set(calls(session).rest(Duration.ofSeconds(5))));
        seconds(5);
        assertThat(rested).hasValue(true);
        sim.spawn("rest", () -> rested.set(calls(session).rest(Duration.ofMinutes(5))));
        sim.runNow();
        session.halt().stop();
        sim.runNow();

        assertThat(rested).hasValue(false);
    }

    @Test
    void anInterruptedWaitDropsTheSession() {
        ports = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(), ports.nanos(),
            (signal, delay) -> {
                throw new InterruptedException();
            }, ports.spawner());
        Session session = sleeper();

        assertThat(calls(session).await(session.halt(), Duration.ofSeconds(1))).isFalse();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(session.state().dropped()).isTrue();
    }

    private Reply send(Session session, CommandResult answer) {
        AtomicReference<Reply> reply = new AtomicReference<>();
        sim.spawn("send", () -> reply.set(calls(session).send("sonos:lounge", new Reads(), LOUNGE, () -> answer)));
        sim.runNow();
        return reply.get();
    }

    @Test
    void whatIsAnsweredIsSaid() {
        Session session = sleeper();

        assertThat(send(session, new CommandResult.Done("c"))).isEqualTo(Reply.done("c"));
        assertThat(send(session, new CommandResult.NotApplied("superseded"))).isEqualTo(Reply.failed("superseded"));
        assertThat(send(session, new CommandResult.Refused("invalid", null))).isEqualTo(Reply.failed("invalid"));
    }

    @Test
    void aSessionThatMayNoLongerActSendsNothing() {
        Session session = sleeper();
        session.change(SessionState::stop);

        assertThat(send(session, new CommandResult.Done("c"))).isEqualTo(Reply.ENDED);
        assertThat(calls(session).guarded("sonos:lounge", () -> new CommandResult.Done("c"))).isEmpty();
        assertThat(calls(session).stopping("sonos:lounge", () -> new CommandResult.Done("c"))).isPresent();
        session.change(SessionState::drop);
        assertThat(calls(session).stopping("sonos:lounge", () -> new CommandResult.Done("c"))).isEmpty();
    }

    @Test
    void aCallIsMarkedForAsLongAsItIsOut() {
        Session session = sleeper();
        AtomicInteger out = new AtomicInteger();
        sim.spawn("send", () -> calls(session).guarded("sonos:lounge", () -> {
            out.set(session.state().calls("sonos:lounge").size());
            return new CommandResult.Done("c");
        }));
        sim.runNow();

        assertThat(out).hasValue(1);
        assertThat(session.state().calls("sonos:lounge")).isEmpty();
    }

    @Test
    void anOlderSessionsCallIsWaitedForOnceAndNoLongerThanTheHandover() {
        Session older = sleeper();
        Session newer = waker(wake(BOTH, List.of(), 10, 40, 20));
        newer.predecessors().add(older);
        var returns = new org.gregochr.liminal.homecontrol.StopSignal();
        older.change(now -> now.calling(Set.of("sonos:lounge"), returns));
        AtomicInteger handed = new AtomicInteger();
        sim.spawn("over", () -> {
            calls(newer).handOver(Set.of("sonos:lounge"));
            handed.incrementAndGet();
            calls(newer).handOver(Set.of("sonos:lounge"));
            handed.incrementAndGet();
        });
        sim.runNow();
        assertThat(handed).hasValue(0);
        sim.run(Duration.ofMinutes(5));

        assertThat(handed).hasValue(2);
        assertThat(newer.overdue()).containsExactly(returns);
    }

    @Test
    void aServiceThatListsNoneOfTheRoomsAskedForIsNotRead() {
        Reads reads = new Reads();
        assertThat(Calls.readable(reads, List.of(LOUNGE))).isEmpty();
        reads.put(LOUNGE, at(room("PLAYING", "x", 1, List.of("lounge"))));

        assertThat(Calls.readable(reads, List.of(BED, LOUNGE))).isPresent();
        assertThat(Calls.readable(reads, List.of(BED))).isEmpty();
    }
}
