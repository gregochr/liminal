package org.gregochr.liminal.service.live;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

class LiveEventsTest {

    private static final LiveState EMPTY = new LiveState(null, List.of(), List.of(), List.of(), null);
    private static final LiveState SNOOZED = new LiveState(null, List.of(),
        List.of(new LiveState.Snooze(3, java.time.Instant.EPOCH)), List.of(), null);
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    /** A browser that writes down what it is sent, and can be made to stop reading. */
    private static class Recording implements Sink {

        private final LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private final CountDownLatch sending = new CountDownLatch(1);
        private final CountDownLatch read = new CountDownLatch(1);
        private volatile boolean reading = true;
        private volatile IOException broken;

        @Override
        public void event(String name, String json) throws IOException {
            write(name + " " + json);
        }

        @Override
        public void heartbeat() throws IOException {
            write("heartbeat");
        }

        private void write(String what) throws IOException {
            if (broken != null) {
                throw broken;
            }
            if (!reading) {
                sending.countDown();
                try {
                    read.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
            got.add(what);
        }

        @Override
        public void close() {
            closed.countDown();
        }

        String next() throws InterruptedException {
            return got.poll(5, TimeUnit.SECONDS);
        }
    }

    private final StateAssembler assembler = mock(StateAssembler.class);
    private final MutableClock clock = new MutableClock();
    private final LiveEvents live = new LiveEvents(assembler, JSON, clock,
        task -> Thread.ofPlatform().daemon().start(task));

    @AfterEach
    void close() {
        live.close();
    }

    private static String state(LiveState state) throws IOException {
        return "state " + JSON.writeValueAsString(state);
    }

    @Test
    void sendsThePictureAtOnceThenOnlyWhatDiffers() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY, EMPTY, SNOOZED);
        Recording browser = new Recording();

        live.open(1, browser);
        assertThat(browser.next()).isEqualTo(state(EMPTY));
        live.changed(1);
        live.heartbeat();
        assertThat(browser.next()).isEqualTo("heartbeat");
        live.changedAll();

        assertThat(browser.next()).isEqualTo(state(SNOOZED));
    }

    @Test
    void aChangeThrowsAwayWhatWasBeingReadForThatUserButARegularLookDoesNot() {
        live.changedAll();
        verify(assembler, never()).invalidate(1);

        live.changed(1);

        verify(assembler).invalidate(1);
    }

    @Test
    void aSessionThatMovesIsSentWithoutTheStoreBeingReadAgain() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY, SNOOZED);
        Recording browser = new Recording();
        live.open(1, browser);
        assertThat(browser.next()).isEqualTo(state(EMPTY));

        live.moved(1);

        assertThat(browser.next()).isEqualTo(state(SNOOZED));
        verify(assembler, never()).invalidate(1);
    }

    @Test
    void failuresGoToThatUsersBrowsersOnly() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        when(assembler.build(2)).thenReturn(EMPTY);
        Recording sam = new Recording();
        Recording alex = new Recording();
        live.open(1, sam);
        live.open(2, alex);
        sam.next();
        alex.next();

        live.sleepFailed(1, "No music");
        live.wakeFailed(1, 7, "No music either");
        live.heartbeat();

        assertThat(sam.next()).isEqualTo("sleep:failed {\"reason\":\"No music\"}");
        assertThat(sam.next()).startsWith("wake:failed {").contains("\"alarmId\":7", "\"reason\":\"No music either\"");
        assertThat(alex.next()).isEqualTo("heartbeat");
    }

    @Test
    void aBrowserThatDoesNotReadNeverBlocksAndIsDroppedOnceItsBacklogIsFull() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        Recording browser = new Recording();
        browser.reading = false;
        live.open(1, browser);
        assertThat(browser.sending.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 0; i <= Browser.BACKLOG; i++) {
            live.sleepFailed(1, "r");
        }

        assertThat(live.open()).isZero();
        browser.read.countDown();
        assertThat(browser.closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(browser.got).containsExactly(state(EMPTY));
    }

    @Test
    void aSendThatTakesTooLongDropsTheBrowser() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        Recording browser = new Recording();
        browser.reading = false;
        live.open(1, browser);
        assertThat(browser.sending.await(5, TimeUnit.SECONDS)).isTrue();

        clock.advance(Browser.STUCK.minus(Duration.ofSeconds(1)));
        live.changed(1);
        live.changed(1);
        assertThat(live.open()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(1));
        live.changed(1);

        assertThat(live.open()).isZero();
        browser.read.countDown();
        assertThat(browser.closed.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aBrowserThatHasGoneIsForgotten() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        Recording browser = new Recording();
        browser.broken = new IOException("Broken pipe");

        live.open(1, browser);
        assertThat(browser.closed.await(5, TimeUnit.SECONDS)).isTrue();
        live.changedAll();

        assertThat(live.open()).isZero();
    }

    @Test
    void aGoneBrowserIsLeftForItsOwnUsersNewsToClear() throws Exception {
        when(assembler.build(2)).thenReturn(EMPTY);
        Recording gone = new Recording();
        gone.broken = new IOException("Broken pipe");
        live.open(2, gone);
        assertThat(gone.closed.await(5, TimeUnit.SECONDS)).isTrue();

        live.changed(1);
        assertThat(live.open()).isEqualTo(1);
        live.changed(2);

        assertThat(live.open()).isZero();
    }

    @Test
    void aPictureThatCannotBeBuiltDoesNotEndTheStream() throws Exception {
        when(assembler.build(1)).thenThrow(new IllegalStateException("x")).thenReturn(SNOOZED);
        Recording browser = new Recording();
        live.open(1, browser);
        live.heartbeat();
        assertThat(browser.next()).isEqualTo("heartbeat");

        live.changed(1);

        assertThat(browser.next()).isEqualTo(state(SNOOZED));
    }

    @Test
    void theEndOfAStreamAndShutdownCloseBrowsers() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        Recording first = new Recording();
        Recording second = new Recording();
        Runnable ended = live.open(1, first);
        live.open(1, second);

        ended.run();
        assertThat(first.closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(live.open()).isEqualTo(1);
        live.close();

        assertThat(second.closed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(live.open()).isZero();
    }

    @Test
    void aWriterThatIsInterruptedClosesItsStreamAndStaysInterrupted() {
        AtomicBoolean closed = new AtomicBoolean();
        Browser browser = new Browser(1, new Sink() {
            @Override
            public void event(String name, String json) {
            }

            @Override
            public void heartbeat() {
            }

            @Override
            public void close() {
                closed.set(true);
            }
        }, assembler, JSON, clock);
        Thread.currentThread().interrupt();

        browser.run();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(closed).isTrue();
        assertThat(browser.gone()).isTrue();
    }

    private Browser unwritten(Sink sink) {
        return new Browser(1, sink, assembler, JSON, clock);
    }

    @Test
    void manyChangesBeforeTheWriterLooksAreOnePictureAndDropNobody() {
        Browser browser = unwritten(new Recording());

        for (int i = 0; i <= Browser.BACKLOG * 2; i++) {
            assertThat(browser.changed()).isTrue();
        }
    }

    @Test
    void aBrowserWithNoRoomLeftIsGivenUpAtTheNextHeartbeat() {
        Browser browser = unwritten(new Recording());
        for (int i = 0; i < Browser.BACKLOG; i++) {
            assertThat(browser.send("x", "{}")).isTrue();
        }

        assertThat(browser.heartbeat()).isFalse();
    }

    @Test
    void aHeartbeatForABrowserThatIsStuckGivesItUp() throws Exception {
        when(assembler.build(1)).thenReturn(EMPTY);
        Recording browser = new Recording();
        browser.reading = false;
        live.open(1, browser);
        assertThat(browser.sending.await(5, TimeUnit.SECONDS)).isTrue();
        clock.advance(Browser.STUCK);

        live.heartbeat();

        assertThat(live.open()).isZero();
        browser.read.countDown();
        assertThat(browser.closed.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
