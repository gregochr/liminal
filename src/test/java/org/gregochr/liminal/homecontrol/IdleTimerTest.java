package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** The real silence timer, without waiting on the clock. */
class IdleTimerTest {

    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
    private final IdleTimer timer = IdleTimer.on(executor);

    @Test
    void itRunsATaskWhenItIsDue() throws InterruptedException {
        CountDownLatch ran = new CountDownLatch(1);

        timer.schedule(Duration.ZERO, ran::countDown);

        assertThat(ran.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        timer.close();
    }

    @Test
    void aCancelledTaskLeavesTheTimerAtOnce() {
        Runnable cancel = timer.schedule(Duration.ofHours(1), () -> { });
        assertThat(executor.getQueue()).hasSize(1);

        cancel.run();

        assertThat(executor.getQueue()).isEmpty();
        timer.close();
    }

    @Test
    void aTaskWaitsForItsDelay() {
        timer.schedule(Duration.ofHours(1), () -> { });

        assertThat(executor.getQueue()).singleElement()
            .satisfies(task -> assertThat(((java.util.concurrent.Delayed) task).getDelay(TimeUnit.MINUTES))
                .isBetween(58L, 60L));
        timer.close();
    }

    @Test
    void onceClosedItTakesNoMore() {
        IdleTimer real = IdleTimer.realTime();

        real.close();
        Duration soon = Duration.ofMillis(1);
        Runnable nothing = () -> { };

        assertThatThrownBy(() -> real.schedule(soon, nothing))
            .isInstanceOf(RejectedExecutionException.class);
    }
}
