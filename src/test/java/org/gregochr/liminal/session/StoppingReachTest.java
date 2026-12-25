package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** How far a stop reaches, and what it keeps its hands off. */
class StoppingReachTest extends Bench {

    private static final String ROOM = "sonos:lounge";

    private static final String LAMP = "hue:" + LAMPS;

    private final List<StopOutcome> heard = new ArrayList<>();

    private void stop(Session session, String name) {
        session.stop(Map.of(name, new Stops.Reason(Stopping.Mode.LIVE, null)));
        new Stopping(session).work(name, heard::add);
        sim.runNow();
    }

    @Test
    void aStopBeforeAnythingWasSentStillQuietensItsRooms() {
        store.before = () -> sim.await(new StopSignal(),
            Duration.ofMinutes(5));
        sonos.playing("radio_one", 20, "lounge");
        startSleep(sleep(List.of("lounge"), List.of()));
        seconds(1);

        engine.stopSleep(USER);
        seconds(10);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void soundWithNoNameInARoomNeverSentAPlayIsLeft() {
        sonos.playing("radio_one", 20, "lounge");
        sonos.room("lounge").favourite = null;
        sonos.favouritesFrom = Instant.MAX;
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));

        stop(session, ROOM);
        seconds(10);

        assertThat(sonos.sent).isEmpty();
        session.quiet().stop();
    }

    @Test
    void aStopGoesOnWatchingWhileACommandIsStillOnItsWay() {
        sonos.playing("radio_one", 20, "lounge");
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));

        stop(session, ROOM);
        sonos.slow("/volume", 30);
        sim.spawn("another", () -> ports.sonos().setVolume("lounge", 20));
        seconds(10);

        assertThat(heard).containsExactly(StopOutcome.STOPPING);
        seconds(60);
    }

    @Test
    void aSilencedSessionSendsItsLightsNothing() {
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of(), List.of(LAMPS)));
        session.quiet().stop();

        stop(session, LAMP);
        seconds(10);

        assertThat(hue.sent).isEmpty();
    }

    @Test
    void aWakesFadeIsAskedOffALightThoughSomebodyHasSinceTurnedItUp() {
        Session session = session(SessionId.wake(ALARM, NOW), wake(List.of(), List.of(LAMPS), 10, 40, 20));
        session.unapplied().put(LAMP, 20);
        hue.groups.get(LAMPS).brightness = BigDecimal.valueOf(80);

        stop(session, LAMP);
        seconds(10);

        assertThat(hue.sent).containsExactly("DELETE /v1/rooms/lamps/ramp");
    }

    @Test
    void aStopsCallIsNotMadeForARoomAnotherSessionHasTaken() {
        Session session = session(SessionId.sleep(USER, NOW), sleep(List.of("lounge"), List.of()));
        session.change(now -> now.take(List.of("lounge"), List.of()));
        AtomicReference<Boolean> made = new AtomicReference<>();

        sim.spawn("stop", () -> made.set(new Calls(session)
            .stopping(ROOM, () -> new CommandResult.Done("command-1")).isPresent()));
        sim.runNow();

        assertThat(made).hasValue(false);
    }
}
