package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ValueTest {

    @Test
    void aSessionsKeysCarryItsKindOwnerAndStart() {
        SessionId sleep = SessionId.sleep(3, Instant.ofEpochSecond(100, 5));
        SessionId wake = SessionId.wake(7, Instant.ofEpochSecond(200));

        assertThat(List.of(sleep.musicKey(), sleep.lightsKey(), wake.musicKey(), wake.lightsKey()))
            .containsExactly("sleep-3-100", "dusk-3-100", "wake-7-200", "wake-7-200");
    }

    @ParameterizedTest
    @CsvSource({"SONOS,sleep-3-100,SLEEP,3,100", "HUE,dusk-3-100,SLEEP,3,100", "SONOS,wake-7-200,WAKE,7,200",
        "HUE,wake-7-200,WAKE,7,200"})
    void aKeyOfLiminalsIsReadBack(ServiceKind service, String key, SessionKind kind, long owner, long start) {
        assertThat(SessionId.parse(service, key)).contains(new SessionId(kind, owner, start));
    }

    @ParameterizedTest
    @CsvSource({"SONOS,dusk-3-100", "HUE,sleep-3-100", "HUE,cinelight-3-100", "HUE,wake-7", "HUE,wake-a-200",
        "HUE,xwake-7-200", "HUE,wake-7-200x", "HUE,"})
    void anythingElseIsNotLiminals(ServiceKind service, String key) {
        assertThat(SessionId.parse(service, key)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aSleepMustLast(int minutes) {
        List<String> rooms = List.of("lounge");
        assertThatThrownBy(() -> new SleepPlan(1, rooms, "radio_one", List.of(), minutes, "linear"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workIsStartedOnAVirtualThreadWithItsName() throws InterruptedException {
        CountDownLatch ran = new CountDownLatch(1);
        AtomicReference<Thread> on = new AtomicReference<>();

        Spawner.virtualThreads().spawn("wake-7-200 music", () -> {
            on.set(Thread.currentThread());
            ran.countDown();
        });

        assertThat(ran.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(on.get().isVirtual()).isTrue();
        assertThat(on.get().getName()).isEqualTo("wake-7-200 music");
    }
}
