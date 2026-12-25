package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Pause;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The small choices a session makes, each reached every time, whatever the threads do. */
class SmallBranchesTest extends EngineFixture {

    private static final Pause INTERRUPTED = (stop, delay) -> {
        throw new InterruptedException();
    };

    private SessionPorts with(Pause pause, Spawner spawner) {
        return new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(), ports.nanos(), pause,
            spawner);
    }

    @Test
    void anInterruptedSaverTriesNoMoreAndStaysInterrupted() {
        AtomicInteger writes = new AtomicInteger();
        Saver saver = new Saver(with(INTERRUPTED, (name, work) -> work.run()), "saves", () -> {
            writes.incrementAndGet();
            throw new IllegalStateException("database down");
        });

        saver.save();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(writes).hasValue(1);
    }

    @Test
    void anInterruptedWaitForAReadKeepsTheInterrupt() {
        StoreRead<String> read = StoreRead.start((name, work) -> { }, "read", () -> "found",
            LoggerFactory.getLogger(SmallBranchesTest.class), "failed");

        boolean answered = read.await(INTERRUPTED, Duration.ofSeconds(1));

        assertThat(Thread.interrupted()).isTrue();
        assertThat(answered).isFalse();
        assertThat(read.answer()).isNull();
    }

    @Test
    void theMonotonicScaleIsAClockInUtc() {
        Calls.Ticks ticks = new Calls.Ticks(ports);

        assertThat(ticks.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(ticks.withZone(ZoneOffset.ofHours(2))).isSameAs(ticks);
        assertThat(ticks.instant()).isEqualTo(ports.tick());
    }

    private static Optional<ResourceState> resource(boolean online, Integer volume, Boolean on, BigDecimal level) {
        return Optional.of(new ResourceState(new Reported(online, false, "PLAYING", List.of("lounge"), "lounge",
            "radio_one", volume, false, false, on, level, null), null, null));
    }

    @Test
    void onlyALevelThatIsHeardIsKept() {
        Session session = new Session(SessionId.sleep(USER, NOW), sleep(),
            Records.of(SessionId.sleep(USER, NOW), sleep(), NOW, NOW),
            new SessionContext(ports, (user, title, body) -> { }, null, store));

        Kept.rooms(session, List.of("lounge"), path -> resource(false, 30, null, null));
        Kept.rooms(session, List.of("bed1"), path -> resource(true, null, null, null));

        assertThat(session.note("sonos:lounge").level()).isNull();
        assertThat(session.note("sonos:bed1").level()).isNull();
        assertThat(Kept.level(resource(true, null, null, null))).isEmpty();
        assertThat(Kept.level(resource(true, null, true, null))).contains(Note.OFF);
        assertThat(Kept.level(resource(true, null, false, BigDecimal.TEN))).contains(Note.OFF);
        assertThat(Kept.level(resource(true, null, true, BigDecimal.TEN))).contains(10);
    }

    @ParameterizedTest
    @CsvSource(value = {
        "20, 20, null, true", "20, 20, 40, true", "10, 20, null, true", "30, 20, null, false",
        "10, 20, 40, false", "null, 20, null, false", "null, 20, 40, false"}, nullValues = "null")
    void aVolumeIsOursAsItWasSeenOrFurtherDownASleepsFade(Integer volume, Integer seen, Integer target,
            boolean ours) {
        assertThat(EndActions.own(volume, seen, target)).isEqualTo(ours);
    }

    @Test
    void aStopWhileAnEndsPauseIsOnTheWireEndsIt() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        AtomicReference<CompletableFuture<StopOutcome>> pressed = new AtomicReference<>();
        // Pressed as the end's own pause arrives, so that its answer finds the session stopped.
        sonos.before = line -> {
            if (line.endsWith("/pause") && pressed.get() == null) {
                pressed.set(engine.stopSleep(USER));
            }
        };
        minutes(40);

        assertThat(pressed.get()).isDone();
        assertThat(news).contains("ended SLEEP");
        assertThat(alerts).isEmpty();
    }
}
