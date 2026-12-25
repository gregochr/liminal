package org.gregochr.liminal.service.live;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** One stream's queue and its writer. */
class BrowserTest {

    /** Writes down what it is sent. */
    private static class Recording implements Sink {

        private final List<String> got = new ArrayList<>();
        private final CountDownLatch first = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void event(String name, String json) throws IOException {
            got.add(name);
            first.countDown();
        }

        @Override
        public void heartbeat() {
            got.add("heartbeat");
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    private final Recording sink = new Recording();
    private final Browser browser =
        new Browser(1, sink, mock(StateAssembler.class), new ObjectMapper(), new MutableClock());

    @Test
    void aBrowserThatDoesNotTakeWhatWaitsForItIsGivenUpOnceTheQueueIsFull() {
        for (int i = 0; i < Browser.BACKLOG; i++) {
            assertThat(browser.send("sleep:failed", "{}")).isTrue();
        }

        assertThat(browser.heartbeat()).isFalse();
        browser.end();
        assertThat(browser.gone()).isTrue();
    }

    @Test
    void endingAWaitingWriterClosesTheStreamWithoutSendingAnythingMore()
            throws InterruptedException {
        browser.send("sleep:failed", "{}");
        Thread writer = Thread.ofPlatform().daemon().start(browser);
        assertThat(sink.first.await(5, TimeUnit.SECONDS)).isTrue();
        // Ended only once it waits for more: ended sooner, it would leave without taking what wakes it.
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (writer.getState() != Thread.State.WAITING) {
            assertThat(System.nanoTime()).isLessThan(until);
            Thread.onSpinWait();
        }

        browser.end();

        assertThat(writer.join(Duration.ofSeconds(5))).isTrue();
        assertThat(sink.closed.getCount()).isZero();
        assertThat(sink.got).containsExactly("sleep:failed");
    }
}
