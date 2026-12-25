package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** What to answer a person who pressed Stop, without keeping them waiting long. */
@Component
@Slf4j
public class StopAnswers {

    private final Duration patience;

    /** Waits three seconds for the end to be known. */
    @Autowired
    public StopAnswers() {
        this(Duration.ofSeconds(3));
    }

    StopAnswers(Duration patience) {
        this.patience = patience;
    }

    /** The outcome, or {@code STOPPING} while it is not yet known. */
    public StopOutcome of(CompletableFuture<StopOutcome> outcome) {
        try {
            return outcome.get(patience.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return StopOutcome.STOPPING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return StopOutcome.STOPPING;
        } catch (ExecutionException e) {
            log.error("A stop failed", e);
            return StopOutcome.COULD_NOT_STOP;
        }
    }
}
