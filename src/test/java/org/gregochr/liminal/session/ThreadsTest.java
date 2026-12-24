package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** On real threads, held at latches: what only shows when two things truly happen at once. */
@Timeout(120)
class ThreadsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    /** Lets a test hold a thread at a point, and hear that it has got there. */
    private static final class Gate {

        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch open = new CountDownLatch(1);

        void pass() {
            reached.countDown();
            await(open);
        }

        void reached() {
            await(reached);
        }

        void open() {
            open.countDown();
        }
    }

    private static void await(CountDownLatch latch) {
        within(60, latch);
    }

    private static void within(int seconds, CountDownLatch latch) {
        try {
            assertThat(latch.await(seconds, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private SessionEngine real;
    private SessionPorts threads;
    private final CountDownLatch handingOver = new CountDownLatch(1);

    @BeforeEach
    void realThreads() {
        threads = new SessionPorts(new HomeControlSonos(sonos.http.url()), new HomeControlHue(hue.http.url()),
            ports.followed(), sim.clock, System::nanoTime, (signal, delay) -> {
                if (delay.equals(Calls.HANDOVER)) {
                    handingOver.countDown();
                }
                signal.await(delay);
            }, Spawner.virtualThreads());
        real = engineWith((userId, title, body) -> alerts.add(title));
    }

    @AfterEach
    void shutDown() {
        real.shutdown();
    }

    private SessionEngine engineWith(Alerts told) {
        return new SessionEngine(threads, told, new SessionObserver() {
        }, store);
    }

    /** A hook that holds the first request of this kind, and a latch for one that follows it. */
    private static Consumer<String> holding(String start, Gate gate) {
        boolean[] held = new boolean[1];
        return line -> {
            boolean first;
            synchronized (held) {
                first = line.startsWith("POST") && line.endsWith(start) && !held[0];
                held[0] |= first;
            }
            if (first) {
                gate.pass();
            }
        };
    }

    private static Consumer<String> telling(String end, CountDownLatch latch) {
        return line -> {
            if (line.startsWith("POST") && line.endsWith(end)) {
                latch.countDown();
            }
        };
    }

    @Test
    void anOlderSessionsCallOnTheWireIsWaitedForBeforeTheWakesFirst() {
        sonos.playing("radio_one", 30, "lounge");
        Gate gate = new Gate();
        CountDownLatch woke = new CountDownLatch(1);
        sonos.before = holding("/lounge/ramp", gate);
        real.startSleep(sleep(ONE, List.of()));
        gate.reached();
        sonos.after = telling("/favourites/radio_one", woke);

        real.startWake(wake(ONE, List.of(), 50, 50, 0), sim.clock.instant().plus(Duration.ofMinutes(10)));

        // The wake is waiting for the older call, and has sent nothing.
        await(handingOver);
        assertThat(woke.getCount()).isEqualTo(1);
        gate.open();
        await(woke);

        assertThat(sonos.ramps).isEmpty();
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(sonos.room("lounge").volume).isEqualTo(50);
    }

    @Test
    void aStopDuringAPlayHoldsWhenASessionStartsElsewhere() {
        Gate gate = new Gate();
        CountDownLatch paused = new CountDownLatch(1);
        sonos.before = holding("/lounge/favourites/radio_one", gate);
        real.startSleep(sleep(ONE, List.of()));
        gate.reached();
        sonos.after = telling("/lounge/pause", paused);

        real.stopSleep(USER);
        await(paused);
        real.startSleep(sleep(List.of("bed1"), List.of()));
        CountDownLatch again = new CountDownLatch(1);
        sonos.after = line -> {
            synchronized (sonos) {
                // A pause sent after the play has landed.
                int played = sonos.done.indexOf("play lounge [lounge]");
                if (line.endsWith("/lounge/pause") && played >= 0
                        && sonos.done.lastIndexOf("pause lounge") > played) {
                    again.countDown();
                }
            }
        };
        gate.open();
        await(again);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void aHangingDatabaseDoesNotDelayAStop() {
        sonos.playing("radio_one", 30, "lounge");
        CountDownLatch ramping = new CountDownLatch(1);
        CountDownLatch paused = new CountDownLatch(1);
        sonos.after = telling("/lounge/ramp", ramping);
        real.startSleep(sleep(ONE, List.of()));
        await(ramping);
        Gate database = new Gate();
        store.before = database::pass;
        sonos.after = telling("/lounge/pause", paused);

        real.stopSleep(USER);

        await(paused);
        database.open();
    }

    @Test
    void aPushThatHangsDelaysNoOtherAlarm() {
        Gate push = new Gate();
        SessionEngine hanging = engineWith((userId, title, body) -> push.pass());
        sonos.room("study").online = false;
        CountDownLatch played = new CountDownLatch(2);
        sonos.after = line -> {
            if (line.startsWith("POST") && line.endsWith("/favourites/radio_one")) {
                played.countDown();
            }
        };

        hanging.startWake(wake(List.of("lounge", "study"), List.of(), 10, 40, 20),
            sim.clock.instant().plus(Duration.ofMinutes(10)));
        push.reached();
        hanging.startWake(new WakePlan(USER, 8, NOW, List.of("bed1"), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 20)), sim.clock.instant().plus(Duration.ofMinutes(10)));

        await(played);
        push.open();
        hanging.shutdown();
    }

    @Test
    void aStopBeforeTheFirstSnapshotIsHeard() {
        sonos.playing("radio_one", 30, "lounge");
        CountDownLatch ramping = new CountDownLatch(1);
        sonos.after = telling("/lounge/ramp", ramping);
        real.startSleep(sleep(ONE, List.of()));
        await(ramping);
        real.shutdown();
        sonos.listed = false;
        SessionEngine again = engineWith((userId, title, body) -> alerts.add(title));
        again.resume();
        sonos.listed = true;
        CountDownLatch paused = new CountDownLatch(1);
        sonos.after = telling("/lounge/pause", paused);

        again.stopSleep(USER);

        await(paused);
        again.shutdown();
    }

    @Test
    void oneFiringBegunOnTwoThreadsAtOnceIsOneWake() {
        Gate gate = new Gate();
        store.before = () -> { };
        WakeRuns runs = new WakeRuns(real, threads, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> {
                gate.pass();
                return Optional.of(wake(ONE, List.of(), 10, 40, 20));
            });
        CountDownLatch ramping = new CountDownLatch(1);
        sonos.after = telling("/lounge/ramp", ramping);

        runs.fire(ALARM, USER, NOW);
        gate.reached();
        Thread other = Thread.ofPlatform().start(() -> runs.fire(ALARM, USER, NOW));
        try {
            other.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        gate.open();
        await(ramping);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/favourites/radio_one")).hasSize(1);
        assertThat(store.saved).hasSize(1);
    }

    /** An engine whose waits of one length are over at once, as if their time had run out. */
    private SessionEngine impatient(Duration over, SessionObserver observer) {
        SessionPorts hurried = new SessionPorts(threads.sonos(), threads.hue(), threads.followed(), threads.clock(),
            threads.nanos(), (signal, delay) -> {
                if (!delay.equals(over)) {
                    signal.await(delay);
                }
            }, threads.spawner());
        return new SessionEngine(hurried, (userId, title, body) -> alerts.add(title), observer, store);
    }

    @Test
    void anOlderCallThatDoesNotComeBackIsNotWaitedForForEver() {
        sonos.playing("radio_one", 30, "lounge");
        SessionEngine engine2 = impatient(Calls.HANDOVER, new SessionObserver() {
        });
        Gate gate = new Gate();
        CountDownLatch woke = new CountDownLatch(1);
        sonos.before = holding("/lounge/ramp", gate);
        engine2.startSleep(sleep(ONE, List.of()));
        gate.reached();
        sonos.after = telling("/favourites/radio_one", woke);

        engine2.startWake(wake(ONE, List.of(), 50, 50, 0), sim.clock.instant().plus(Duration.ofMinutes(10)));

        // Before the client's 12 s read timeout ends the older call, so the wake did not wait for it to come back.
        within(9, woke);
        gate.open();
        engine2.shutdown();
    }

    @Test
    void screenNewsThatHangsDelaysNoMusic() {
        Gate screens = new Gate();
        SessionEngine told = new SessionEngine(threads, (userId, title, body) -> { }, new SessionObserver() {
            @Override
            public void started(SessionView view) {
                screens.pass();
            }
        }, store);
        CountDownLatch played = new CountDownLatch(1);
        sonos.after = telling("/favourites/radio_one", played);

        told.startSleep(sleep(ONE, List.of()));

        screens.reached();
        await(played);
        screens.open();
        told.shutdown();
    }

    @Test
    void aDatabaseThatHangsHoldsAWakeNoLongerThanItsWait() {
        Gate database = new Gate();
        store.before = database::pass;
        // The wake's wait for its save is over at once; the save itself stays stuck.
        SessionEngine engine2 = impatient(Duration.ofSeconds(10), new SessionObserver() {
        });
        CountDownLatch played = new CountDownLatch(1);
        sonos.after = telling("/favourites/radio_one", played);

        engine2.startWake(wake(ONE, List.of(), 10, 40, 20), sim.clock.instant().plus(Duration.ofMinutes(10)));

        await(played);
        engine2.shutdown();
        database.open();
    }
}
