package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** What can go wrong once a session is under way. */
class EdgeTest extends EngineFixture {

    private void running(SessionKind kind) {
        if (kind == SessionKind.SLEEP) {
            startSleep(sleep());
        } else {
            startWake(wake());
        }
        minutes(1);
    }

    private long posts(FakeApi fake, String end) {
        return fake.sent.stream().filter(line -> line.endsWith(end)).count();
    }

    private void failTwice() {
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
    }

    @Test
    void aFadeEndedBeforeItWasEverSeenIsPostedAsItWouldStandNow() {
        startSleep(sleep());
        seconds(3);
        sonos.endRamp(LOUNGE, "failed", null);

        minutes(1);

        assertThat(posts(sonos, "/ramp")).isEqualTo(2);
        // A sleep has no level to give for a start in the past: it goes from now, and ends when it would have.
        assertThat(sonos.ramps.get(LOUNGE).endAt()).isBetween(NOW.plusSeconds(1800), NOW.plusSeconds(1810));
        assertThat(sonos.ramps.get(LOUNGE).key).isEqualTo(SLEEP_KEY);
    }

    @Test
    void afterARestartTheLightsFadeIsPostedAgainToo() {
        running(SessionKind.SLEEP);
        hue.restart();

        minutes(1);

        assertThat(posts(hue, "/ramp")).isEqualTo(2);
        assertThat(hue.ramps.get(LAMPS).key).isEqualTo(DUSK_KEY);
    }

    @Test
    void aFadeRefusedAtTheStartIsTriedAgain() {
        sonos.fail("/ramp", FakeApi.Fault.UNKNOWN_KEY, 2);

        startSleep(sleep());
        minutes(1);

        assertThat(applied("ramp ")).containsExactly("ramp rooms/lounge " + SLEEP_KEY);
    }

    @Test
    void aWakesMusicPausedLongAfterARestartIsPushed() {
        running(SessionKind.WAKE);
        sonos.restart();
        minutes(3);

        sonos.room("lounge").playback = "PAUSED";
        sonos.room("bed1").playback = "PAUSED";
        sonos.cancel(LOUNGE, "paused");
        minutes(1);

        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void afterARestartAWakeThatCannotGetItsMusicBackGivesUp() {
        running(SessionKind.WAKE);
        sonos.restart();
        sonos.room("lounge").playback = "STOPPED";
        sonos.room("bed1").playback = "STOPPED";
        sonos.fail("favourites/radio_one", FakeApi.Fault.OFFLINE, 100);

        minutes(15);

        assertThat(alerts).contains("Wake-up failed");
        assertThat(posts(sonos, "/ramp")).isEqualTo(1);
        assertThat(sonos.ramps).isEmpty();
    }

    @Test
    void aRoomThatCannotBeReadIsWaitedForBeforeTheFallback() {
        running(SessionKind.SLEEP);
        failTwice();
        minutes(26);
        sonos.down = true;
        minutes(3);
        assertThat(applied("pause")).isEmpty();
        sonos.down = false;
        seconds(20);

        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
    }

    @Test
    void aRoomThatStaysUnreadableIsGivenUpOn() {
        running(SessionKind.SLEEP);
        failTwice();
        sonos.down = true;

        minutes(75);

        assertThat(alerts).containsExactly("Cannot check the music", "Fade did not finish");
    }

    @ParameterizedTest
    @CsvSource({"before the repost", "waiting for the room", "reading the room", "waiting for the end",
        "trying the fallback"})
    void stopWhileAFadeIsBeingPutRightIsAtOnceAndFinal(String when) {
        running(SessionKind.SLEEP);
        switch (when) {
            case "before the repost" -> sonos.endRamp(LOUNGE, "failed", null);
            case "waiting for the room" -> {
                sonos.restart();
                sonos.listed = false;
            }
            case "reading the room" -> {
                failTwice();
                sonos.down = true;
                minutes(28);
            }
            case "waiting for the end" -> failTwice();
            default -> {
                failTwice();
                sonos.fail("/pause", FakeApi.Fault.OFFLINE, 3);
                minutes(28);
                seconds(4);
            }
        }
        seconds(7);
        long ramps = posts(sonos, "/ramp");
        sonos.down = false;
        sonos.listed = true;

        engine.stopSleep(USER);
        minutes(60);

        assertThat(posts(sonos, "/ramp")).isEqualTo(ramps);
        assertThat(sonos.ramps).isEmpty();
        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void stopWhileAMutedRoomIsBeingUnmutedSendsNoPlay() {
        sonos.playing("radio_one", 25, "lounge", "bed1");
        sonos.room("lounge").muted = true;
        sonos.room("bed1").muted = true;
        sonos.after = line -> {
            if (line.endsWith("/unmute")) {
                sonos.after = other -> { };
                engine.stopWake(USER, ALARM);
            }
        };

        startWake(wake());
        minutes(2);

        assertThat(posts(sonos, "/unmute")).isEqualTo(1);
        assertThat(applied("play")).isEmpty();
    }

    @Test
    void stopWhileALevelIsBeingRetriedEndsIt() {
        hue.fail("/light", FakeApi.Fault.OFFLINE, 100);
        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 0));
        seconds(20);

        engine.stopWake(USER, ALARM);
        seconds(5);
        long tried = posts(hue, "/light");
        minutes(20);

        assertThat(posts(hue, "/light")).isEqualTo(tried);
        assertThat(alerts).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = FakeApi.Fault.class, names = {"STALE", "OFFLINE"})
    void aPauseThatIsNotTakenHasLandedIfTheRoomIsSilent(FakeApi.Fault fault) {
        running(SessionKind.SLEEP);
        sonos.cancel(LOUNGE, "deleted");
        sonos.fail("/pause", fault, 100);
        sonos.before = line -> {
            if (line.endsWith("/pause")) {
                sonos.room("lounge").playback = "STOPPED";
                sonos.room("bed1").playback = "STOPPED";
            }
        };

        engine.stopSleep(USER);
        minutes(2);

        // One from the stop, and one more from the thread it interrupted: then no more.
        assertThat(posts(sonos, "/pause")).isBetween(1L, 2L);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aRoomStillChangingIsNotSilent() {
        running(SessionKind.SLEEP);
        sonos.cancel(LOUNGE, "deleted");
        sonos.room("lounge").playback = "TRANSITIONING";
        sonos.fail("/pause", FakeApi.Fault.STALE, 3);

        engine.stopSleep(USER);
        seconds(20);

        assertThat(posts(sonos, "/pause")).isGreaterThanOrEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLEEP", "WAKE"})
    void aFadeThatTurnsUpAfterTheStopsCallsIsStoppedToo(SessionKind kind) {
        running(kind);
        FakeRamp music = sonos.ramps.get(LOUNGE);
        FakeRamp light = hue.ramps.get(LAMPS);
        AtomicInteger pauses = new AtomicInteger();
        AtomicInteger offs = new AtomicInteger();
        sonos.after = line -> {
            if (line.endsWith("/pause") && pauses.getAndIncrement() == 0) {
                sonos.ramps.put(LOUNGE, music);
            }
        };
        hue.after = line -> {
            if ((line.endsWith("/off") || line.startsWith("DELETE")) && offs.getAndIncrement() == 0) {
                hue.ramps.put(LAMPS, light);
            }
        };

        engine.stopSleep(USER);
        engine.stopWake(USER, ALARM);
        minutes(2);

        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
    }

    @Test
    void aNewSessionStartedWhileAPauseIsOnTheWayEndsThePauses() {
        running(SessionKind.SLEEP);
        sonos.fail("/pause", FakeApi.Fault.STALE, 100);
        sonos.before = line -> {
            if (line.endsWith("/pause")) {
                sonos.before = other -> { };
                startWake(wake());
            }
        };

        engine.stopSleep(USER);
        minutes(2);

        assertThat(posts(sonos, "/pause")).isEqualTo(1);
        assertThat(alerts).isEmpty();
        // The wake has the rooms: its own fade runs and its music plays.
        assertThat(sonos.ramps.get(LOUNGE).key).isEqualTo(WAKE_KEY);
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void aPartThatBreaksIsToldToTheUser() {
        ports = new SessionPorts(ports.sonos(), ports.hue(), service -> {
            if (service == ServiceKind.HUE) {
                throw new IllegalStateException("no follower");
            }
            return sonos.followed();
        }, sim.clock, ports.nanos(), sim, sim);
        engine = engine();

        startSleep(sleep());
        minutes(1);

        assertThat(alerts).containsExactly("Something went wrong");
        assertThat(applied("ramp ")).hasSize(1);
    }

    @Test
    void anInterruptedWaitSendsNothingMore() {
        AtomicInteger waits = new AtomicInteger();
        ports = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), sim.clock, ports.nanos(), (signal,
            delay) -> {
            if (waits.getAndIncrement() == 0) {
                throw new InterruptedException();
            }
            sim.await(signal, delay);
        }, sim);
        engine = engine();

        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);

        assertThat(sonos.sent).doesNotContain("POST /v1/rooms/lounge/pause");
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void anObserverNeedHearNothing() {
        engine = new SessionEngine(ports, (userId, title, body) -> alerts.add(title), new SessionObserver() {
        }, store);
        sonos.room("lounge").online = false;
        sonos.room("bed1").online = false;

        startSleep(sleep());
        minutes(45);

        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aStopLongAfterAWakeThatOnlyLitTheRoomSendsNothing() {
        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 0));
        minutes(1);
        List<String> before = List.copyOf(hue.sent);

        engine.stopWake(USER, ALARM);
        sim.run(Duration.ofSeconds(5));

        assertThat(hue.sent).isEqualTo(before);
        assertThat(engine.sessions(USER)).isEmpty();
    }
}
