package org.gregochr.liminal.service.alarm;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Waits no longer than a bound for the database or the schedule, on the paths that ring, stop and snooze an alarm: one
 * that hangs, rather than fails, must not hold them. One that has not answered counts as one that cannot be read. What
 * was asked goes on by itself and may still be done, so what is run here must be right if it lands late.
 */
@Component
public class StoreBound {

    static final Duration BOUND = Duration.ofSeconds(5);

    private final Executor executor;
    private final Duration bound;

    /** Makes it. */
    @Autowired
    public StoreBound(Executor backgroundExecutor) {
        this(backgroundExecutor, BOUND);
    }

    StoreBound(Executor executor, Duration bound) {
        this.executor = executor;
        this.bound = bound;
    }

    /**
     * What the work answers, or what it throws.
     *
     * @throws QueryTimeoutException if it has not answered within the bound
     */
    <T> T get(Supplier<T> work) {
        FutureTask<T> task = new FutureTask<>(work::get);
        executor.execute(task);
        try {
            return task.get(bound.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new QueryTimeoutException("The database did not answer in time", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new QueryTimeoutException("The database was not waited for", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    void run(Runnable work) {
        get(() -> {
            work.run();
            return null;
        });
    }
}
