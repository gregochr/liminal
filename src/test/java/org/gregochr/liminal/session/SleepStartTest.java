package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A sleep's music part on its own: what it takes for started, and when it gives up. */
class SleepStartTest extends Bench {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private Session session;

    @AfterEach
    void endWhatRuns() {
        // No engine knows this session: nothing else would end it.
        if (session != null) {
            session.abandon();
        }
    }

    private void run() {
        session = session == null ? sleeper() : session;
        sim.spawn("music", () -> new SleepMusic(session, new Calls(session), false).run());
        sim.runNow();
    }

    private boolean began() {
        return session.musicStartedAt() != null;
    }

    private void afterThePlay(Runnable then) {
        sonos.after = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                then.run();
            }
        };
    }

    private void each(String playback) {
        BOTH.forEach(room -> sonos.room(room).playback = playback);
    }

    @Test
    void theRoomsSentAPlayAreSavedWhileItIsStillOut() {
        sonos.slow("/favourites/radio_one", 30);
        session = sleeper();
        session.persisted();

        run();
        seconds(1);

        assertThat(store.get(SLEEP_KEY).getPlayed()).contains("lounge", "bed1");
    }

    @Test
    void withNoRoomOnlineTheMusicHasNotBegun() {
        BOTH.forEach(room -> sonos.room(room).online = false);

        run();
        seconds(5);

        assertThat(began()).isFalse();
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aSleepStoppedWhileTheRoomsAreReadSendsNoPlay() {
        session = sleeper();
        sonos.before = line -> {
            if (line.startsWith("GET /v1/state")) {
                session.change(SessionState::stop);
            }
        };

        run();
        seconds(30);

        assertThat(sonos.sent).isEmpty();
        assertThat(began()).isFalse();
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSleepStoppedOrHaltedWhileThePlayIsOutHasNotBegun(boolean halted) {
        session = sleeper();
        afterThePlay(() -> {
            each("STOPPED");
            if (halted) {
                session.abandon();
            } else {
                session.change(SessionState::stop);
            }
        });

        run();
        seconds(60);

        assertThat(began()).isFalse();
        assertThat(applied("ramp ")).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aSleepThatLosesARoomWhileItWaitsForThePlayGivesUpQuietly() {
        session = sleeper();
        afterThePlay(() -> each("STOPPED"));
        run();
        seconds(5);

        session.change(now -> now.take(List.of("bed1"), List.of()));
        seconds(60);

        assertThat(began()).isFalse();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aSleepThatLosesARoomWhileItFadesIsDone() {
        run();
        seconds(10);

        session.change(now -> now.take(List.of("bed1"), List.of()));
        seconds(10);

        assertThat(sim.alive()).isEmpty();
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void roomsStillOnTheirWayArePlayedAgainAndNotTakenAsStarted() {
        sonos.playing("radio_one", 20, "lounge", "bed1");
        each("TRANSITIONING");

        run();
        seconds(1);

        assertThat(applied("play")).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"1999, 1", "2000, 0"})
    void aRoomStillShownPlayingJustAfterAnOlderSessionsPauseIsPlayed(long after, int plays) {
        sonos.playing("radio_one", 20, "lounge", "bed1");
        Session older = sleeper();
        older.paused();
        session = sleeper();
        session.predecessors().add(older);
        sim.run(Duration.ofMillis(after));

        run();
        seconds(1);

        assertThat(applied("play")).hasSize(plays);
        assertThat(began()).isTrue();
    }

    @Test
    void aSleepOverPlayingMusicSavesTheNameOfWhatPlays() {
        sonos.playing("radio_one", 20, "lounge", "bed1");
        session = session(SessionId.sleep(USER, NOW),
            new SleepPlan(USER, BOTH, "radio_two", List.of(), 30, "logarithmic"));

        run();
        seconds(1);

        assertThat(session.saved(SavedSession::getFavourite)).isEqualTo("radio_one");
        assertThat(applied("play")).isEmpty();
    }
}
