package org.gregochr.liminal.service.alarm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A wait for the database or a lock that is interrupted, and whose firings are being got going. */
class InterruptedStoreTest {

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void anInterruptedWaitForTheDatabaseCountsAsNoAnswerAndIsKept() {
        StoreBound bound = new StoreBound(work -> { }, Duration.ofSeconds(10));
        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> bound.get(() -> "never run")).isInstanceOf(QueryTimeoutException.class)
            .hasCauseInstanceOf(InterruptedException.class);

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void anInterruptedWaitForAnAlarmsLockLeavesTheWorkUndoneAndIsKept() {
        AlarmLocks locks = new AlarmLocks();
        AtomicInteger done = new AtomicInteger();
        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> locks.run(1, done::incrementAndGet)).isInstanceOf(AlarmBusyException.class);

        assertThat(done).hasValue(0);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void oneAlarmBeingGotGoingSaysNothingOfAnother() {
        FiringLedger ledger = new FiringLedger();
        ledger.began(4, 3);

        assertThat(ledger.inFlight(3)).isTrue();
        assertThat(ledger.inFlight(2)).isFalse();
        assertThat(ledger.inFlight(5, 3)).isFalse();
    }
}
