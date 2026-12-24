package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/** The real silence timer. */
class IdleTimerTest {

    @Test
    void itRunsATaskAndNotACancelledOne() throws InterruptedException {
        IdleTimer timer = IdleTimer.realTime();
        CountDownLatch ran = new CountDownLatch(1);
        AtomicBoolean cancelledRan = new AtomicBoolean();
        timer.schedule(Duration.ofSeconds(2), () -> cancelledRan.set(true)).run();

        // The one thread runs tasks in the order they fall due, so this one runs after the cancelled one would have.
        timer.schedule(Duration.ofMillis(2100), ran::countDown);

        assertThat(ran.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(cancelledRan).isFalse();
        timer.close();
    }

    @Test
    void onceClosedItTakesNoMore() {
        IdleTimer timer = IdleTimer.realTime();

        timer.close();

        assertThatThrownBy(() -> timer.schedule(Duration.ofMillis(1), () -> { }))
            .isInstanceOf(RejectedExecutionException.class);
    }
}
