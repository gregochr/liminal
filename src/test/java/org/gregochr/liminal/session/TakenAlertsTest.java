package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** What a newer session has taken is no longer told of by the one it was taken from. */
class TakenAlertsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private final AtomicBoolean once = new AtomicBoolean();

    private Session session(SleepPlan plan) {
        return new Session(SessionId.sleep(USER, NOW), plan, Records.of(SessionId.sleep(USER, NOW), plan, NOW, NOW),
            new SessionContext(ports, (user, title, body) -> alerts.add(title), null, store));
    }

    @Test
    void onlyWhatIsStillHeldIsToldOf() {
        Session session = session(sleep(List.of("lounge", "bed1"), List.of(LAMPS)));
        session.change(now -> now.take(ONE, List.of()));

        session.alertAbout("sonos:lounge", "taken", "");
        session.alertAbout("sonos:bed1", "held", "");
        session.alertMusic("some music", "");
        session.change(now -> now.take(List.of("bed1"), List.of()));
        session.alertMusic("no music", "");
        session.alertAbout("hue:" + LAMPS, "the lamps", "");
        seconds(1);

        assertThat(alerts).containsExactly("held", "some music", "the lamps");
    }

    /** As the clock reaches the deadline, the next request of this kind brings a newer session with it. */
    private void newerAtTheDeadline(FakeApi service, String request, Runnable newer) {
        service.before = line -> {
            if (line.startsWith(request) && !sim.clock.instant().isBefore(NOW.plus(SessionEngine.DEADLINE))
                    && once.compareAndSet(false, true)) {
                newer.run();
            }
        };
    }

    @Test
    void aWakeWhoseRoomsAreTakenDuringItsLastLookIsNotSaidToHaveFailed() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 10_000);
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        newerAtTheDeadline(sonos, "GET /v1/state", () -> startSleep(sleep(ONE, List.of())));

        minutes(12);

        assertThat(once).isTrue();
        assertThat(alerts).doesNotContain("Wake-up failed");
    }

    @Test
    void aWakeWhoseLightsAreTakenDuringItsLastTryIsNotSaidNotToHaveStartedThem() {
        hue.fail("rooms/lamps/ramp", FakeApi.Fault.OFFLINE, 10_000);
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        newerAtTheDeadline(hue, "POST /v1/rooms/lamps/ramp", () -> startSleep(sleep(List.of("bed1"), List.of(LAMPS))));

        minutes(12);

        assertThat(once).isTrue();
        assertThat(alerts).doesNotContain("Lights did not start");
    }

    /** Whether the sleep's music is at its read of whether the rooms are still its own, just before it posts a fade. */
    private static boolean choosing() {
        return Thread.getAllStackTraces().entrySet().stream()
            .filter(thread -> thread.getKey().getName().endsWith(" music"))
            .anyMatch(thread -> Arrays.stream(thread.getValue())
                .anyMatch(frame -> "chosen".equals(frame.getMethodName())));
    }

    @Test
    void aSleepWhoseRoomIsRegroupedByANewerSessionSaysNothingOfIt() {
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);
        sonos.before = line -> {
            if (line.startsWith("GET /v1/state") && choosing() && once.compareAndSet(false, true)) {
                startWake(wake(List.of("bed1"), List.of(), 10, 40, 20));
                sonos.group("lounge", "study");
            }
        };
        sonos.endRamp(LOUNGE, "failed", null);

        minutes(2);

        assertThat(once).isTrue();
        assertThat(alerts).doesNotContain("Fade ended early");
    }

    @Test
    void aWakeWhoseRoomsAreTakenWhileItsPlayIsStillOutIsNotSaidToBeTryingStill() {
        sonos.slow("/favourites/radio_one", 200);
        startWake(wake(ONE, List.of(LAMPS), 10, 40, 20));
        seconds(20);
        startSleep(sleep(ONE, List.of()));

        seconds(60);

        assertThat(alerts).doesNotContain("Wake-up still trying");
    }

    @Test
    void aServiceThatCannotBeReadIsToldOfOnlyForWhatIsStillHeld() {
        Session session = session(sleep(ONE, List.of(LAMPS)));
        Duration unheard = Duration.ofMinutes(20);
        new Silence(session, "the music").heardAfter(unheard);
        new Silence(session, "the lights").heardAfter(unheard);
        session.change(now -> now.take(ONE, List.of(LAMPS)));
        new Silence(session, "the music").heardAfter(unheard);
        new Silence(session, "the lights").heardAfter(unheard);
        seconds(1);

        assertThat(alerts).containsExactly("Cannot check the music", "Cannot check the lights");
    }
}
