package org.gregochr.liminal.session;

import org.gregochr.liminal.service.engine.SessionPhase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Wakes and sleeps carried over a restart of the whole app, or over a crash. */
class RestartEndToEndIT extends EndToEndBase {

    /** Where a session had got to when liminal was restarted. */
    private enum Phase {
        STARTING, RUNNING, STOPPING, ENDED
    }

    @ParameterizedTest
    @EnumSource(Phase.class)
    void aWakeSurvivesARestartAtEachPhase(Phase phase) throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        if (phase == Phase.STARTING) {
            online(false, LOUNGE, BED);
        }
        ring(alarm);
        if (phase == Phase.STOPPING) {
            stopWhileTheRoomsCannotBeReached(alarmPath(alarm, "stop"));
        } else if (phase == Phase.ENDED) {
            sim.run(Duration.ofMinutes(31));
        }
        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        long played = plays();

        restart();

        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        online(true, LOUNGE, BED);
        seconds(30);
        if (phase == Phase.STARTING) {
            assertThat(playing(LOUNGE)).isTrue();
        } else {
            assertThat(plays()).isEqualTo(played);
        }
        if (phase != Phase.STOPPING) {
            assertThat(playing(LOUNGE)).isTrue();
            assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);
        }
        assertSilent();
    }

    @ParameterizedTest
    @EnumSource(Phase.class)
    void aSleepSurvivesARestartAtEachPhase(Phase phase) throws Exception {
        home.signedUpWithRooms();
        if (phase == Phase.STARTING) {
            // A sleep's failed play is not tried again, so its play is held on the wire instead.
            sonos.slow("/favourites/radio_one", 60);
        }
        spawned.clear();
        client.post("/api/sleep/start", 202);
        seconds(5);
        if (phase == Phase.STOPPING) {
            stopWhileTheRoomsCannotBeReached("/api/sleep/stop");
        } else if (phase == Phase.ENDED) {
            sim.run(Duration.ofMinutes(45));
        }
        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        if (phase == Phase.STARTING) {
            // sonos-service restarts too and forgets the play it held. The play sent again is held in its turn, so
            // that it cannot land before the screens are read.
            sonos.restart();
            sonos.slow("/favourites/radio_one", 60);
        }

        restart();

        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        online(true, LOUNGE, BED);
        sim.run(Duration.ofSeconds(90));
        if (phase == Phase.STARTING || phase == Phase.RUNNING) {
            assertThat(playing(LOUNGE)).isTrue();
            assertThat(stop("/api/sleep/stop")).isEqualTo(STOPPING);
        }
        assertSilent();
    }

    @Test
    void aCrashBetweenAFiringAndItsSaveFiresItAgain() throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        app.sql("ALTER TABLE sessions ADD CONSTRAINT no_new CHECK (1 = 0) NOCHECK");
        ring(alarm);
        assertThat(playing(LOUNGE)).isTrue();
        // The crash: the app goes without the wake ever having been saved, and somebody has since paused it.
        app.close();
        seconds(5);
        online(true, LOUNGE, BED);
        sonos.room(LOUNGE).playback = "STOPPED";
        sonos.room(BED).playback = "STOPPED";
        spawned.clear();

        app.start();
        awaitFiring();
        seconds(30);

        assertThat(playing(LOUNGE)).isTrue();
    }

    /** Stops while the speakers have gone, so that the stop cannot land yet. */
    private void stopWhileTheRoomsCannotBeReached(String path) throws Exception {
        online(false, LOUNGE, BED);
        stop(path);
    }
}
