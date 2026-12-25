package org.gregochr.liminal.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** A firing stopped while it was waited for says nothing more. */
class CancelledFiringTest extends EngineFixture {

    /** Due long enough ago that it is past its deadline. */
    private static final Instant LONG_AGO = NOW.minus(Duration.ofHours(1));

    private WakeRuns runs;

    private final AtomicBoolean once = new AtomicBoolean();

    @BeforeEach
    void makeRuns() {
        runs = wakeRuns();
        wakes.put(ALARM, wake(List.of("lounge"), List.of(), 10, 40, 20));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 30})
    void aMissedAlarmStoppedWhileItIsSavedIsNotToldOf(int seconds) {
        // The first call asks whether it is saved; the second saves it.
        AtomicBoolean asked = new AtomicBoolean();
        store.before = () -> {
            if (asked.getAndSet(true) && once.compareAndSet(false, true)) {
                runs.stop(USER, ALARM);
                sim.hold(Duration.ofSeconds(seconds));
            }
        };

        runs.fire(ALARM, USER, LONG_AGO);
        minutes(1);

        assertThat(once).isTrue();
        assertThat(alerts).isEmpty();
        // The record only keeps the same firing from being taken up again.
        engine.shutdown();
        seconds(1);
        engine = engine();
        engine.resume();
        wakeRuns().fire(ALARM, USER, LONG_AGO);
        minutes(1);
        assertThat(alerts).isEmpty();
    }

    /**
     * The same engine's alarm firing, the read of its settings never answering, stopped the moment the firing's own
     * thread looks at a clock once so long has passed: after it has seen that it is not stopped, and before it tells
     * anything.
     */
    private WakeRuns stoppedOnALook(boolean wall, Duration after) {
        Clock clock = new Clock() {
            @Override
            public Instant instant() {
                if (wall) {
                    looked(after);
                }
                return ports.clock().instant();
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        SessionPorts watched = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), clock, () -> {
            if (!wall) {
                looked(after);
            }
            return ports.nanos().getAsLong();
        }, ports.pause(), ports.spawner());
        WakePlans hung = (alarmId, firedAt) -> {
            // Hung, so that the only looks at a clock are the waits' own and the telling's.
            sim.hold(Duration.ofHours(1));
            return Optional.empty();
        };
        runs = new WakeRuns(engine, watched, (userId, title, body) -> alerts.add(title), store, hung);
        return runs;
    }

    private void looked(Duration after) {
        if (Thread.currentThread().getName().startsWith("sim fire ")
                && !ports.clock().instant().isBefore(NOW.plus(after)) && once.compareAndSet(false, true)) {
            runs.stop(USER, ALARM);
        }
    }

    @Test
    void anAlarmStoppedAsItsSettingsAreStillBeingReadIsNotSaidToBeTryingStill() {
        stoppedOnALook(false, Duration.ofSeconds(60)).fire(ALARM, USER, NOW);
        minutes(12);

        assertThat(once).isTrue();
        assertThat(alerts).isEmpty();
    }

    @Test
    void anAlarmStoppedAsItsSettingsAreGivenUpOnIsNotSaidToHaveFailed() {
        stoppedOnALook(true, Duration.ofMinutes(10)).fire(ALARM, USER, NOW);
        minutes(12);

        assertThat(once).isTrue();
        assertThat(alerts).containsExactly("Wake-up still trying");
    }
}
