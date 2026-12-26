package org.gregochr.liminal.service.alarm;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** What the ledger remembers of what was called off and of what rang. */
class FiringLedgerTest {

    private static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    private static final Instant FELL_DUE = NOW.minusSeconds(30);

    private final FiringLedger ledger = new FiringLedger();

    @Test
    void theLatestCallOffIsTheOneThatCountsAndAnEarlierCancelDoesNotPayIt() {
        ledger.callOff(4, 1, NOW);
        ledger.callOff(4, 1, NOW.minusSeconds(60));

        ledger.cancelled(4, 1, NOW.minusSeconds(60));

        assertThat(ledger.calledOff(4, 1, false, NOW)).isTrue();
        assertThat(ledger.cancelsOwed()).containsEntry(new FiringLedger.Owner(4, 1), NOW);
    }

    @Test
    void whatIsTooOldToMatterIsForgotten() {
        ledger.callOff(4, 1, NOW);
        ledger.rang(4, 1, NOW);
        ledger.callOffSnooze(4, 2, NOW);

        ledger.callOff(4, 3, NOW.plus(FiringLedger.KEPT).plusSeconds(1));

        assertThat(ledger.calledOff(4, 1, false, NOW)).isFalse();
        assertThat(ledger.calledOff(4, 2, true, NOW)).isFalse();
        assertThat(ledger.rangSince(4, 1, FELL_DUE)).isFalse();
        assertThat(ledger.cancelsOwed()).containsOnlyKeys(new FiringLedger.Owner(4, 3));
    }

    @Test
    void aLaterCallOffMovesTheTimeOn() {
        ledger.callOff(4, 1, NOW.minusSeconds(60));
        ledger.callOff(4, 1, NOW);

        assertThat(ledger.calledOff(4, 1, false, NOW)).isTrue();
    }

    @Test
    void onlyAFiringDueSinceThenIsOneThatRangSince() {
        ledger.rang(4, 1, NOW.minusSeconds(60));

        assertThat(ledger.rangSince(4, 1, NOW)).isFalse();
        assertThat(ledger.rangSince(4, 1, NOW.minusSeconds(61))).isTrue();
        assertThat(ledger.rangSince(4, 2, NOW.minusSeconds(61))).isFalse();
    }
}
