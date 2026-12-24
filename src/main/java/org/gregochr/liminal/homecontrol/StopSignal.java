package org.gregochr.liminal.homecontrol;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Tells a waiting piece of work to give up: Stop must always win. */
public final class StopSignal {

    private final CountDownLatch latch = new CountDownLatch(1);

    /** Asks whatever waits on this signal to stop. */
    public void stop() {
        latch.countDown();
    }

    /**
     * Whether a stop was asked for.
     *
     * @return true after {@link #stop()}
     */
    public boolean stopped() {
        return latch.getCount() == 0;
    }

    /**
     * Waits until a stop is asked for, at most this long.
     *
     * @param patience how long to wait
     * @return true if a stop was asked for
     * @throws InterruptedException if the thread is interrupted
     */
    public boolean await(Duration patience) throws InterruptedException {
        return latch.await(patience.toNanos(), TimeUnit.NANOSECONDS);
    }
}
