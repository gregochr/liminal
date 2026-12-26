package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/** How a command of unknown fate is settled. */
class SettlerTest extends SettlerFixture {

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
    void theAnswerIsAskedForEverySecondWhileThereIsAnId() {
        for (int i = 0; i < 32; i++) {
            reads.lookups.add(found("running"));
        }
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        // 400 ms a read puts one wait less than a second short of the 30 s, which must not cut it.
        reads.onCommand = () -> clock.advance(Duration.ofMillis(400));

        settle(ID, null);

        assertThat(waits).hasSize(32).containsOnly(Duration.ofSeconds(1));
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
    void theThirtySecondsDoNotCutAWaitForACommandKnownToHaveEnded() {
        for (int i = 0; i < 25; i++) {
            reads.states.add(Optional.empty());
        }
        reads.states.add(Optional.of(IDLE));
        reads.onState = () -> clock.advance(Duration.ofMillis(400));

        assertThat(settler.settle(new CommandResult.Unknown("device-timeout", null, true), ROOM, null,
            MutableClock.START.plusSeconds(600), stop)).isEqualTo(new Settlement.Ended(null, IDLE));
        assertThat(waits).hasSize(25).containsOnly(Duration.ofSeconds(1));
    }

    @Test
    void aDeadlinePassingBetweenTheLookAndTheWaitNeverMakesTheWaitNegative() {
        reads.lookups.add(found("running"));
        List<Duration> asked = new ArrayList<>();
        Clock ticking = new Clock() {
            private Instant now = MutableClock.START;

            @Override
            public Instant instant() {
                now = now.plusMillis(400);
                return now;
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                throw new UnsupportedOperationException();
            }
        };
        Settler hurried = new Settler(reads, ticking, (signal, delay) -> asked.add(delay));

        assertThat(hurried.settle(unknown(ID), ROOM, null, MutableClock.START.plusMillis(2600), stop))
            .isEqualTo(new Settlement.TimedOut());
        assertThat(asked).isNotEmpty().allSatisfy(wait -> assertThat(wait).isPositive());
    }

    @Test
    void aStopThatArrivesAsTheAnswerIsReadStillWins() {
        reads.states.add(Optional.of(INSTALLED));
        reads.onState = stop::stop;

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
    }

    @Test
    void aSignalAlreadyStoppedAsksTheServiceNothing() {
        reads.states.add(Optional.of(INSTALLED));
        reads.lookups.add(found("running"));
        stop.stop();

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.stateReads).isEmpty();
        assertThat(reads.commandReads).isEmpty();
        assertThat(waits).isEmpty();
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
}
