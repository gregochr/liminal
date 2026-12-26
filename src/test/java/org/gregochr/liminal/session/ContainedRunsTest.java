package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/** A thread that cannot be had, or that fails, leaves nothing silent, counted for ever or waited for. */
class ContainedRunsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    /** The names of the threads there are none to be had for. */
    private volatile Predicate<String> refused = name -> false;

    /** Run by the next wait of a thread whose name holds the first: it breaks that thread. */
    private final AtomicReference<Breaking> breaking = new AtomicReference<>();

    private WakeRuns runs;

    private record Breaking(String thread, Runnable first) {
    }

    @BeforeEach
    void makeThreadsFail() throws IOException {
        ports = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(), ports.nanos(),
            this::pause, (name, work) -> {
                if (refused.test(name)) {
                    throw new OutOfMemoryError("unable to create a thread");
                }
                sim.spawn(name, work);
            });
        engine = null;
        engine = engine();
        runs = wakeRuns();
        wakes.put(ALARM, wake(ONE, List.of(), 10, 40, 20));
    }

    private void pause(StopSignal stop, Duration delay) throws InterruptedException {
        Breaking next = breaking.get();
        if (next != null && Thread.currentThread().getName().contains(next.thread())
                && breaking.compareAndSet(next, null)) {
            next.first().run();
            throw new IllegalStateException("broken");
        }
        sim.await(stop, delay);
    }

    private void refuse(String part) {
        refused = name -> name.contains(part);
    }

    private void refuseNothing() {
        refused = name -> false;
    }

    @Test
    void aFiringThatFailsIsToldOnceAndCanBeFiredAgain() {
        AtomicReference<WakePlan> plan = new AtomicReference<>();
        WakeRuns broken = new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> plan.get() == null ? null : Optional.of(plan.get()));

        CompletableFuture<Fired> failed = broken.fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(alerts).containsExactly("Alarm failed");
        assertThat(failed).isCompletedWithValue(Fired.GIVEN_UP);
        plan.set(wakes.get(ALARM));
        broken.fire(ALARM, USER, NOW);
        seconds(5);
        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).hasSize(1);
    }

    @Test
    void aFiringStoppedBeforeItFailsIsNotToldOf() {
        breaking.set(new Breaking("fire ", () -> runs.stop(USER, ALARM)));

        CompletableFuture<Fired> fired = runs.fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(breaking).hasValue(null);
        assertThat(fired).isCompletedWithValue(Fired.CANCELLED);
        assertThat(alerts).isEmpty();
        assertThat(applied("play")).isEmpty();
    }

    @Test
    void aFiringThatFailsBecauseOfAShutdownIsNeitherToldNorSettled() {
        breaking.set(new Breaking("fire ", () -> runs.close()));
        sonos.down = true;

        CompletableFuture<Fired> fired = runs.fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(alerts).isEmpty();
        assertThat(fired).isNotDone();
    }

    @Test
    void workQueuedBehindADrainThatIsUnderWayHasItsThread() {
        Outbox outbox = new Outbox((name, work) -> { }, "outbox");

        assertThat(outbox.add(() -> { })).isTrue();
        assertThat(outbox.add(() -> { })).isTrue();
        assertThat(new Outbox((name, work) -> {
            throw new OutOfMemoryError("unable to create a thread");
        }, "outbox").add(() -> { })).isFalse();
    }

    @Test
    void aFiringWithNoThreadIsToldAndCanBeFiredAgain() {
        refuse("fire ");

        CompletableFuture<Fired> fired = runs.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(alerts).containsExactly("Alarm failed");
        assertThat(fired).isCompletedWithValue(Fired.GIVEN_UP);
        refuseNothing();
        runs.fire(ALARM, USER, NOW);
        seconds(5);
        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void withNoThreadForTheAlertEitherItIsStillSent() {
        refused = name -> name.startsWith("fire ") || "alert".equals(name);

        runs.fire(ALARM, USER, NOW);

        assertThat(alerts).containsExactly("Alarm failed");
    }

    @Test
    void aWakeWithNoThreadForItsSavesRingsAndIsKnownToBeUnsaved() {
        refuse(" saves");

        CompletableFuture<Fired> fired = runs.fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(fired).isCompletedWithValue(Fired.UNSAVED);
        assertThat(applied("play")).hasSize(1);
    }

    private static WakePlan lightsOnly() {
        return new WakePlan(USER, ALARM, NOW, List.of(), null, List.of(HueGroup.parse(LAMPS)),
            new WakePlan.Levels(10, 40, 20), "Nothing will sound.");
    }

    /** A firing whose read of the settings does this before it answers. */
    private void fireReading(Runnable meanwhile) {
        WakeRuns[] reading = new WakeRuns[1];
        reading[0] = new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            new WakePlans() {
                @Override
                public Optional<WakePlan> wake(long alarmId, Instant firedAt) {
                    meanwhile.run();
                    return Optional.of(lightsOnly());
                }

                @Override
                public void startingWithout(WakePlan plan) {
                    news.add("without " + plan.lacking());
                }
            });
        runs = reading[0];
        runs.fire(ALARM, USER, NOW);
        seconds(30);
    }

    @Test
    void whatAWakeStartsWithoutIsToldOnceItStarts() {
        fireReading(() -> { });

        assertThat(alerts).containsExactly("No wake-up music");
        assertThat(news).contains("without Nothing will sound.");
    }

    @Test
    void plansThatHaveNothingToAddStillHaveTheirOwnerToldWhatIsMissing() {
        new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store,
            (alarmId, firedAt) -> Optional.of(lightsOnly())).fire(ALARM, USER, NOW);
        seconds(30);

        assertThat(alerts).containsExactly("No wake-up music");
    }

    @Test
    void whatAStoppedWakeWouldHaveLackedIsNotToldOf() {
        fireReading(() -> runs.stop(USER, ALARM));

        assertThat(alerts).isEmpty();
        assertThat(news).doesNotContain("without Nothing will sound.");
    }

    @Test
    void aReadWithNoThreadHasFailedAndTheWakeGoesAhead() {
        refuse("saved " + ALARM);

        runs.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void savedSessionsWithNoThreadToReadThemAreAskedForAgain() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.shutdown();
        seconds(1);
        engine = engine();
        refuse("saved sessions");

        engine.resume();
        seconds(30);
        refuseNothing();
        seconds(30);

        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void aSavedSessionThatCannotBeTakenUpIsTold() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.shutdown();
        seconds(1);
        store.saved.get(SLEEP_KEY).setKind("NONE");
        engine = engine();

        engine.resume();
        seconds(5);

        assertThat(alerts).containsExactly("Something went wrong");
    }

    @Test
    void aWakeWithNoThreadForItsWatchStillSeeksItsMusic() {
        refuse(" watch");

        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(10);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSleepWithNoThreadForItsSaveWatchStillStarts() {
        refuse("save watch");

        startSleep(sleep(ONE, List.of()));
        seconds(10);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aPartWithNoThreadIsToldAndTheOthersGoOn() {
        refuse(" music");

        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        seconds(30);

        assertThat(alerts).containsExactly("Something went wrong");
        assertThat(hue.sent).anyMatch(sent -> sent.contains("rooms/lamps/ramp"));
        assertThat(news).doesNotContain("ended WAKE");
    }

    @Test
    void aSessionWithNoThreadForAnyPartIsOverAndDoesNotRefuseTheNext() {
        refuse(" music");

        startSleep(sleep(ONE, List.of()));
        seconds(5);

        assertThat(news).contains("ended SLEEP");
        assertThat(engine.sessions(USER)).isEmpty();
        refuseNothing();
        assertThat(engine.startSleep(sleep(ONE, List.of()))).isPresent();
    }

    @Test
    void whatIsToSayWithNoThreadGoesWithTheNext() {
        refuse(" news");
        startSleep(sleep(ONE, List.of()));
        seconds(5);
        refuseNothing();

        minutes(41);

        assertThat(news).startsWith("started SLEEP").contains("ended SLEEP");
    }

    private void stopThatGivesUp() {
        CompletableFuture<StopOutcome> outcome = engine.stopSleep(USER);
        seconds(10);
        assertThat(outcome).isCompletedWithValue(StopOutcome.COULD_NOT_STOP);
        assertThat(alerts).containsExactly("Could not stop");
    }

    private void aLaterPressPauses() {
        CompletableFuture<StopOutcome> outcome = engine.stopSleep(USER);
        seconds(10);
        assertThat(outcome).isCompletedWithValue(StopOutcome.STOPPING);
        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aStopWithNoThreadSaysSoAndALaterPressIsSent() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        refuse(" stop ");

        stopThatGivesUp();
        assertThat(bodies).singleElement().asString().contains("could not stop the music");

        refuseNothing();
        aLaterPressPauses();
    }

    @Test
    void aStopWhoseThreadFailsSaysSoAndALaterPressIsSent() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        // Nothing can be sent to a room that is away, so the thread waits, and breaks, having sent nothing.
        sonos.room("lounge").online = false;
        breaking.set(new Breaking(" stop ", () -> { }));

        stopThatGivesUp();

        sonos.room("lounge").online = true;
        aLaterPressPauses();
    }

    @Test
    void aStopOfLightsWithNoThreadNamesTheLights() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        refuse(" stop ");

        engine.stopSleep(USER);
        seconds(10);

        assertThat(bodies).singleElement().asString().contains("could not stop the lights in lamps");
    }

    @Test
    void aStopThatGaveUpLeavesNothingCounted() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        refuse(" stop ");

        engine.stopSleep(USER);
        seconds(10);

        assertThat(news).contains("ended SLEEP");
        assertThat(store.get(SLEEP_KEY).getEndedAt()).isNotNull();
    }
}
