package org.gregochr.liminal.service;

import java.time.Duration;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class LoginThrottleServiceTest {

    private static final String IP = "203.0.113.7";
    private static final String OTHER_IP = "198.51.100.42";

    private final MutableClock clock = new MutableClock();
    private LoginThrottleService service;

    @BeforeEach
    void setUp() {
        service = new LoginThrottleService(clock);
    }

    @Test
    void allowsLoginsUntilTheUsernameAndIpThresholdIsReached() {
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1; i++) {
            service.recordFailure("alice", IP);
            assertThat(service.isBlocked("alice", IP)).isFalse();
        }
        service.recordFailure("alice", IP);

        assertThat(service.isBlocked("alice", IP)).isTrue();
        assertThat(service.retryAfterSeconds("alice", IP)).isPositive();
    }

    @Test
    void anAttackerCannotLockTheRealOwnerOutOfTheirOwnAddress() {
        // The reason this is keyed per username+IP rather than per username. A plain account
        // lockout hands out a denial of service against a named user — and locking someone
        // out of their own alarms is worse than the guessing it prevents.
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP * 2; i++) {
            service.recordFailure("alice", OTHER_IP);
        }

        assertThat(service.isBlocked("alice", OTHER_IP))
                .as("the attacker throttles themselves")
                .isTrue();
        assertThat(service.isBlocked("alice", IP))
                .as("the real owner, at their own address, is unaffected")
                .isFalse();
    }

    @Test
    void spreadingGuessesAcrossUsernamesStillTripsThePerIpLimit() {
        // Otherwise an attacker just rotates usernames and never hits a limit.
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_IP; i++) {
            service.recordFailure("user" + i, IP);
        }

        assertThat(service.isBlocked("someone-entirely-new", IP)).isTrue();
    }

    @Test
    void aSuccessfulLoginClearsThatUsersCounterButNotTheIpCounter() {
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1; i++) {
            service.recordFailure("alice", IP);
        }
        service.recordSuccess("alice", IP);

        // Alice gets a clean slate...
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1; i++) {
            service.recordFailure("alice", IP);
            assertThat(service.isBlocked("alice", IP)).isFalse();
        }

        // ...but the IP budget was not refunded. One success among many failures is what a
        // successful brute force looks like, so clearing it would let an attacker reset their
        // budget using any account they already own.
        int ipFailuresSoFar = (LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1) * 2;
        for (int i = ipFailuresSoFar; i < LoginThrottleService.MAX_FAILURES_PER_IP; i++) {
            service.recordFailure("bob", IP);
        }
        assertThat(service.isBlocked("carol", IP)).isTrue();
    }

    @Test
    void usernameCasingIsNotAFreeExtraBudget() {
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP; i++) {
            service.recordFailure("alice", IP);
        }

        assertThat(service.isBlocked("ALICE", IP)).isTrue();
        assertThat(service.isBlocked("Alice", IP)).isTrue();
    }

    @Test
    void aNullUsernameDoesNotThrow() {
        // The body is a free-form Map, so username can simply be absent.
        assertThatCode(() -> {
            service.recordFailure(null, IP);
            service.isBlocked(null, IP);
            service.recordSuccess(null, IP);
        }).doesNotThrowAnyException();
    }

    @Test
    void nothingIsBlockedBeforeAnyFailures() {
        assertThat(service.isBlocked("alice", IP)).isFalse();
        assertThat(service.retryAfterSeconds("alice", IP)).isEqualTo(1);
    }

    private void fail(int times) {
        for (int i = 0; i < times; i++) {
            service.recordFailure("alice", IP);
        }
    }

    @Test
    void failuresOlderThanTheWindowAreNotCounted() {
        fail(LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1);
        clock.advance(LoginThrottleService.WINDOW.plusSeconds(1));

        fail(LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP - 1);

        assertThat(service.isBlocked("alice", IP)).isFalse();
    }

    @Test
    void theWaitToldCountsDownAndABlockEnds() {
        assertThat(service.retryAfterSeconds("alice", IP)).isEqualTo(1);
        fail(LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP);
        assertThat(service.retryAfterSeconds("alice", IP)).isEqualTo(LoginThrottleService.BLOCK.toSeconds());

        clock.advance(Duration.ofMinutes(1));
        assertThat(service.retryAfterSeconds("alice", IP))
            .isEqualTo(LoginThrottleService.BLOCK.toSeconds() - 60);
        assertThat(service.isBlocked("alice", IP)).isTrue();
        clock.advance(LoginThrottleService.BLOCK);

        assertThat(service.isBlocked("alice", IP)).isFalse();
        assertThat(service.retryAfterSeconds("alice", IP)).isEqualTo(1);
    }

    @Test
    void failuresWhileBlockedDoNotPutTheEndOfTheBlockBack() {
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP; i++) {
            service.recordFailure("alice", IP);
        }
        clock.advance(Duration.ofMinutes(10));
        service.recordFailure("alice", IP);
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(service.isBlocked("alice", IP)).isFalse();
    }

    @Test
    void eachUsernameHasItsOwnCountAtAnAddressAndCaseDoesNotMakeAnother() {
        for (int i = 0; i < LoginThrottleService.MAX_FAILURES_PER_USER_AND_IP; i++) {
            service.recordFailure("Alice", IP);
        }

        assertThat(service.isBlocked("alice", IP)).isTrue();
        assertThat(service.isBlocked("bob", IP)).isFalse();
        assertThat(service.isBlocked(null, IP)).isFalse();
    }
}
