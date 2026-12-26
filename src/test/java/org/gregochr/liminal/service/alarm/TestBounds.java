package org.gregochr.liminal.service.alarm;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** Store calls bounded for a test: by a generous time where nothing hangs, a short one where something is held. */
final class TestBounds {

    static final Executor THREADS = task -> Thread.ofPlatform().daemon().start(task);

    private TestBounds() {
    }

    static StoreBound generous() {
        return new StoreBound(THREADS, Duration.ofSeconds(10));
    }

    static CompletableFuture<Void> started(Runnable work) {
        return CompletableFuture.runAsync(work, THREADS);
    }

    static void finishes(Runnable work) throws Exception {
        started(work).get(5, TimeUnit.SECONDS);
    }
}
