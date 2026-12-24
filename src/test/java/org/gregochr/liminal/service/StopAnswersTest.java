package org.gregochr.liminal.service;

import org.gregochr.liminal.session.StopOutcome;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class StopAnswersTest {

    private final StopAnswers answers = new StopAnswers(Duration.ofMillis(10));

    @Test
    void saysWhatItCameTo() {
        assertThat(new StopAnswers().of(CompletableFuture.completedFuture(StopOutcome.REGROUPED)))
            .isEqualTo(StopOutcome.REGROUPED);
    }

    @Test
    void saysStoppingWhileTheEndIsNotKnown() {
        assertThat(answers.of(new CompletableFuture<>())).isEqualTo(StopOutcome.STOPPING);
    }

    @Test
    void aStopThatFailedCouldNotStop() {
        assertThat(answers.of(CompletableFuture.failedFuture(new IllegalStateException())))
            .isEqualTo(StopOutcome.COULD_NOT_STOP);
    }

    @Test
    void anInterruptedWaitSaysStoppingAndStaysInterrupted() {
        Thread.currentThread().interrupt();

        assertThat(answers.of(new CompletableFuture<>())).isEqualTo(StopOutcome.STOPPING);
        assertThat(Thread.interrupted()).isTrue();
    }
}
