package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/** Every way an unknown command is settled, on a clock only the waiting moves. */
class SettlerTest {

    private static final String ID = "00000000-0000-4000-8000-000000000042";
    private static final String OTHER = "00000000-0000-4000-8000-000000000043";
    private static final String ROOM = "rooms/lounge";
    private static final Instant STARTS = MutableClock.START.plusSeconds(5);
    private static final RampExpectation EXPECTED = new RampExpectation(ROOM, "sleep-1", STARTS, BigDecimal.ZERO);

    private final MutableClock clock = new MutableClock();
    private final StopSignal stop = new StopSignal();
    private final Reads reads = new Reads();
    private final List<Duration> waits = new ArrayList<>();
    private final Settler settler = new Settler(reads, clock, (signal, delay) -> {
        waits.add(delay);
        clock.advance(delay);
    });

    /** A service that answers from scripts; the last entry of a script repeats. */
    private final class Reads implements ServiceReads {

        private final Deque<Optional<ServiceState>> states = new ArrayDeque<>();
        private final Deque<CommandLookup> lookups = new ArrayDeque<>();
        private final List<Duration> stateReads = new ArrayList<>();
        private final List<Duration> commandReads = new ArrayList<>();
        private Runnable onState = () -> { };
        private Runnable onCommand = () -> { };

        @Override
        public Optional<ServiceState> state() {
            stateReads.add(clock.elapsed());
            onState.run();
            return states.size() > 1 ? states.poll() : states.peek();
        }

        @Override
        public CommandLookup command(String commandId) {
            assertThat(commandId).isEqualTo(ID);
            commandReads.add(clock.elapsed());
            onCommand.run();
            return lookups.size() > 1 ? lookups.poll() : lookups.peek();
        }
    }

    private static ServiceState state(RampMember ramp) {
        return new ServiceState(Map.of(ROOM, new ResourceState(null, null, ramp)));
    }

    private static RampMember ramp(String commandId, String key, BigDecimal to, Instant startAt) {
        return new RampMember(commandId, key, "linear", BigDecimal.TEN, to, null, null, 60_000, startAt, null, true,
            "running", 0, null, null);
    }

    private static final ServiceState IDLE = state(null);
    private static final ServiceState INSTALLED = state(ramp(OTHER, "sleep-1", new BigDecimal("0.00"), STARTS));

    private static CommandOutcome outcome(String status) {
        return new CommandOutcome(ID, "ramp", status, null, null, null, null, null, null, null);
    }

    private static CommandLookup found(String status) {
        return new CommandLookup.Found(outcome(status));
    }

    private static CommandResult.Unknown unknown(String id) {
        return new CommandResult.Unknown("no-answer", id);
    }

    private Settlement settle(String id, RampExpectation ramp) {
        return settler.settle(unknown(id), ROOM, ramp, MutableClock.START.plusSeconds(600), stop);
    }

    private static List<Duration> seconds(int... values) {
        return java.util.Arrays.stream(values).mapToObj(Duration::ofSeconds).toList();
    }

    @Test
    void withAnIdTheCommandIsReadUntilItHasEndedAndThenAFreshState() {
        reads.lookups.add(found("queued"));
        reads.lookups.add(found("running"));
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));

        Settlement settled = settle(ID, null);

        assertThat(settled).isEqualTo(new Settlement.Ended(outcome("succeeded"), IDLE));
        assertThat(reads.commandReads).isEqualTo(seconds(0, 1, 2));
        assertThat(reads.stateReads).isEqualTo(seconds(2));
    }

    @Test
    void aStatusAddedLaterIsNotTakenForTheEnd() {
        reads.lookups.add(found("waiting-somehow"));
        reads.lookups.add(found("failed"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Ended(outcome("failed"), IDLE));
        assertThat(reads.commandReads).hasSize(2);
    }

    @Test
    void aStatusAddedLaterCountsOnceItSaysWhenItFinished() {
        CommandOutcome finished = new CommandOutcome(ID, "ramp", "new-way", null, null, null, null, null, null,
            MutableClock.START);
        assertThat(finished.ended()).isTrue();
        assertThat(outcome("new-way").ended()).isFalse();
        assertThat(new CommandOutcome(ID, "ramp", null, null, null, null, null, null, null, null).ended())
            .isFalse();
        for (String status : List.of("succeeded", "failed", "dropped_stale", "superseded", "merged", "cancelled",
                "abandoned")) {
            assertThat(outcome(status).ended()).as(status).isTrue();
        }
    }

    @Test
    void withoutAnIdTheThirtySecondsACommandMayRunAreWaitedOutBeforeTheStateIsRead() {
        reads.states.add(Optional.of(IDLE));

        Settlement settled = settle(null, null);

        assertThat(settled).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(reads.stateReads).isEqualTo(seconds(30));
        assertThat(waits).hasSize(30).containsOnly(Duration.ofSeconds(1));
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void theLastWaitIsCutSoThatTheThirtySecondsAreExact() {
        reads.states.add(Optional.of(IDLE));
        reads.lookups.add(new CommandLookup.NotFound());
        reads.onCommand = () -> clock.advance(Duration.ofMillis(250));

        settle(ID, null);

        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(30));
        assertThat(waits.get(waits.size() - 1)).isEqualTo(Duration.ofMillis(750));
    }

    @Test
    void aCommandTheServiceForgotIsSettledByWaitingOut() {
        reads.lookups.add(new CommandLookup.NotFound());
        reads.states.add(Optional.of(IDLE));

        Settlement settled = settle(ID, null);

        assertThat(settled).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(reads.commandReads).hasSize(1);
        assertThat(reads.stateReads).isEqualTo(seconds(30));
    }

    @Test
    void aCommandForgottenAfterThirtySecondsIsSettledAtOnce() {
        for (int i = 0; i < 40; i++) {
            reads.lookups.add(new CommandLookup.Unavailable());
        }
        reads.lookups.add(new CommandLookup.NotFound());
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(reads.stateReads).isEqualTo(seconds(40));
    }

    @Test
    void anUnreachableServiceIsAskedUntilItAnswers() {
        reads.lookups.add(new CommandLookup.Unavailable());
        reads.lookups.add(found("failed"));
        reads.states.add(Optional.empty());
        reads.states.add(Optional.empty());
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Ended(outcome("failed"), IDLE));
        assertThat(reads.commandReads).hasSize(2);
        assertThat(reads.stateReads).isEqualTo(seconds(1, 2, 3));
    }

    @Test
    void aRampIsInstalledAsSoonAsAFreshStateShowsItThoughItsCommandStillRuns() {
        reads.lookups.add(found("running"));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
        assertThat(reads.stateReads).isEqualTo(seconds(0, 1, 2));
        assertThat(reads.commandReads).hasSize(2);
    }

    @Test
    void aRampWhoseResponseWasLostIsInstalledWithoutWaitingThirtySeconds() {
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(null, EXPECTED)).isEqualTo(new Settlement.Installed(null));
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void aRampRebasedByAVolumeNudgeIsStillKnownByItsCommandId() {
        reads.states.add(Optional.of(state(ramp(ID, "sleep-1", BigDecimal.ZERO, STARTS.plusSeconds(90)))));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
    }

    @Test
    void aRampWithoutAStartIsKnownByItsKeyAndTarget() {
        reads.states.add(Optional.of(state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, null))));
        RampExpectation noStart = new RampExpectation(ROOM, "sleep-1", null, BigDecimal.ZERO);

        assertThat(settle(null, noStart)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void aStartIsComparedToTheMillisecondAsTheServiceWritesIt() {
        reads.states.add(Optional.of(INSTALLED));
        RampExpectation fine = new RampExpectation(ROOM, "sleep-1", STARTS.plusNanos(999_999), BigDecimal.ZERO);

        assertThat(settle(null, fine)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void somebodyElsesRampIsNotThisOne() {
        List<ServiceState> others = List.of(
            state(ramp(OTHER, "sleep-2", BigDecimal.ZERO, STARTS)),
            state(ramp(OTHER, "sleep-1", BigDecimal.ONE, STARTS)),
            state(ramp(OTHER, "sleep-1", null, STARTS)),
            state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, STARTS.plusSeconds(1))),
            state(ramp(OTHER, "sleep-1", BigDecimal.ZERO, null)),
            new ServiceState(Map.of("rooms/bed1", INSTALLED.resource(ROOM).orElseThrow())),
            IDLE);
        for (ServiceState other : others) {
            assertThat(EXPECTED.installedIn(other, null)).as(other.toString()).isFalse();
            assertThat(EXPECTED.installedIn(other, ID)).as(other.toString()).isFalse();
        }
        assertThat(EXPECTED.installedIn(INSTALLED, null)).isTrue();
    }

    @Test
    void theExpectationIsMadeFromThePost() {
        RampRequest ramp = new RampRequest("sleep-1", "linear", null, BigDecimal.ZERO, null, null, 1000, STARTS,
            false);

        assertThat(RampExpectation.of(ROOM, ramp)).isEqualTo(EXPECTED);
    }

    @Test
    void aRampThatNeverAppearsIsSettledByItsEndedCommand() {
        reads.lookups.add(found("running"));
        reads.lookups.add(found("failed"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Ended(outcome("failed"), IDLE));
    }

    @Test
    void aRampThatNeverAppearsWithoutAnIdIsSettledAfterThirtySeconds() {
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(null, EXPECTED)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aRampThatAppearsOnlyInTheStateReadAfterItsCommandEndedIsInstalled() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Installed(ID));
        assertThat(reads.stateReads).hasSize(2);
    }

    @Test
    void theCallersDeadlineEndsTheWaitExactly() {
        reads.lookups.add(found("running"));

        Settlement settled = settler.settle(unknown(ID), ROOM, null, MutableClock.START.plusMillis(2500), stop);

        assertThat(settled).isEqualTo(new Settlement.TimedOut());
        assertThat(clock.elapsed()).isEqualTo(Duration.ofMillis(2500));
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofMillis(500));
    }

    @Test
    void aDeadlineAlreadyPastStillLooksOnce() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settler.settle(unknown(ID), ROOM, null, MutableClock.START.minusSeconds(1), stop))
            .isEqualTo(new Settlement.Ended(outcome("succeeded"), IDLE));
    }

    @Test
    void aStopDuringAWaitEndsItWithNoMoreReads() {
        reads.lookups.add(found("running"));
        Settler stopping = new Settler(reads, clock, (signal, delay) -> signal.stop());

        Settlement settled = stopping.settle(unknown(ID), ROOM, null, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).hasSize(1);
        assertThat(reads.stateReads).isEmpty();
    }

    @Test
    void aStopDuringAWaitForARampMeansItsStateIsNotReadAgain() {
        reads.states.add(Optional.of(IDLE));
        Settler stopping = new Settler(reads, clock, (signal, delay) -> signal.stop());

        Settlement settled = stopping.settle(unknown(ID), ROOM, EXPECTED, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(reads.stateReads).hasSize(1);
    }

    @Test
    void theAnswerIsAskedForEverySecondWhileThereIsAnId() {
        for (int i = 0; i < 32; i++) {
            reads.lookups.add(found("running"));
        }
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        reads.onCommand = () -> clock.advance(Duration.ofMillis(250));

        settle(ID, null);

        assertThat(waits).hasSize(32).containsOnly(Duration.ofSeconds(1));
    }

    @Test
    void aStopIsSeenByAWaiterAndByWhoeverAsks() throws InterruptedException {
        StopSignal signal = new StopSignal();
        assertThat(signal.await(Duration.ZERO)).isFalse();
        assertThat(signal.stopped()).isFalse();

        signal.stop();

        assertThat(signal.await(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
        assertThat(signal.stopped()).isTrue();
    }

    @Test
    void aStopWinsOverARampThatTheSameReadShowsInstalled() {
        reads.states.add(Optional.of(INSTALLED));
        reads.onState = stop::stop;

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void aStopDuringAStateReadStopsBeforeTheCommandIsAskedFor() {
        reads.states.add(Optional.of(IDLE));
        reads.onState = stop::stop;

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void aStopDuringACommandReadStopsBeforeTheStateIsRead() {
        reads.lookups.add(found("succeeded"));
        reads.onCommand = stop::stop;

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.stateReads).isEmpty();
    }

    @Test
    void aStopDuringTheFinalStateReadWins() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        reads.onState = stop::stop;

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
    }

    @Test
    void aStopBeforeItStartsMeansNothingIsLearned() {
        stop.stop();
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
    }

    @Test
    void anInterruptedWaitStopsAndKeepsTheInterrupt() {
        reads.lookups.add(found("running"));
        Settler interrupted = new Settler(reads, clock, (signal, delay) -> {
            throw new InterruptedException();
        });

        Settlement settled = interrupted.settle(unknown(ID), ROOM, null, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void anInterruptSeenByAReadStopsIt() {
        reads.lookups.add(found("succeeded"));
        reads.onCommand = () -> Thread.currentThread().interrupt();

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void aStopEndsARealWaitThatWouldOtherwiseLastAnHour() throws InterruptedException {
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread waiting = Thread.ofPlatform().daemon().start(() -> {
            try {
                Pause.realTime().await(stop, Duration.ofHours(1));
            } catch (InterruptedException e) {
                failed.set(e);
            }
        });
        Instant giveUp = Instant.now().plusSeconds(FakeService.PATIENCE_SECONDS);
        while (waiting.getState() != Thread.State.TIMED_WAITING) {
            assertThat(Instant.now()).isBefore(giveUp);
            Thread.onSpinWait();
        }

        stop.stop();

        assertThat(waiting.join(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
        assertThat(failed.get()).isNull();
    }

    private static ServiceState pending(String resource) {
        return new ServiceState(Map.of(resource, new ResourceState(null, OTHER, null)));
    }

    @Test
    void withoutAnIdACommandStillPendingAfterThirtySecondsIsStillWaitedFor() {
        for (int i = 0; i < 4; i++) {
            reads.states.add(Optional.of(pending(ROOM)));
        }
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(null, null)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(reads.stateReads).isEqualTo(seconds(30, 31, 32, 33, 34));
    }

    @Test
    void aForgottenCommandStillPendingAfterThirtySecondsIsStillWaitedFor() {
        reads.lookups.add(new CommandLookup.NotFound());
        reads.states.add(Optional.of(pending(ROOM)));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(reads.stateReads).isEqualTo(seconds(30, 31));
    }

    @Test
    void somethingPendingOnAnotherResourceDoesNotHoldItUp() {
        ServiceState elsewhere = pending("rooms/bed1");
        reads.states.add(Optional.of(elsewhere));

        assertThat(settle(null, null)).isEqualTo(new Settlement.Ended(null, elsewhere));
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void somethingThatStaysPendingEndsAtTheDeadlineAsUnsettled() {
        reads.states.add(Optional.of(pending(ROOM)));

        assertThat(settler.settle(unknown(null), ROOM, null, MutableClock.START.plusSeconds(40), stop))
            .isEqualTo(new Settlement.TimedOut());
        assertThat(clock.elapsed()).isEqualTo(Duration.ofSeconds(40));
    }

    @Test
    void aCommandTheServiceSaysHasEndedNeedsNothingElseToBeIdle() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(pending(ROOM)));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Ended(outcome("succeeded"), pending(ROOM)));
        assertThat(clock.elapsed()).isZero();
    }

    @Test
    void anAnswerThatSaidTheCommandHadEndedNeedsNoWait() {
        reads.states.add(Optional.of(pending(ROOM)));

        Settlement settled = settler.settle(new CommandResult.Unknown("device-timeout", null, true), ROOM, null,
            MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Ended(null, pending(ROOM)));
        assertThat(clock.elapsed()).isZero();
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void anEndedRampCommandIsStillLookedForInTheState() {
        reads.states.add(Optional.of(INSTALLED));

        assertThat(settler.settle(new CommandResult.Unknown("device-timeout", null, true), ROOM, EXPECTED,
            MutableClock.START.plusSeconds(600), stop)).isEqualTo(new Settlement.Installed(null));
    }

    @Test
    void aLostRampResponseIsSettledAgainstARealService() throws IOException {
        try (FakeService service = new FakeService()) {
            service.hangUp("POST", "/v1/rooms/lounge/ramp");
            service.answer("GET", "/v1/state", 200, "{\"resources\":{\"rooms/lounge\":{\"ramp\":{"
                + "\"rampKey\":\"sleep-1\",\"to\":0,\"startAt\":\"2026-12-14T22:00:05.000Z\"}}}}");
            HomeControlSonos sonos = new HomeControlSonos(service.url());
            RampRequest post = new RampRequest("sleep-1", "linear", null, BigDecimal.ZERO, null, null, 1000, STARTS,
                false);
            CommandResult lost = sonos.startRamp("lounge", post);
            assertThat(lost).isInstanceOf(CommandResult.Unknown.class);

            Settlement settled = new Settler(sonos, clock, Pause.realTime())
                .settle((CommandResult.Unknown) lost, ROOM, RampExpectation.of(ROOM, post),
                    MutableClock.START.plusSeconds(600), stop);

            assertThat(settled).isEqualTo(new Settlement.Installed(null));
        }
    }
}
