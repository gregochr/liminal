package org.gregochr.liminal.session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The search for a wake's music, on its own. */
class WakeSeekTest extends Bench {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private final AtomicReference<Boolean> found = new AtomicReference<>();

    private Session session;

    @AfterEach
    void endTheSearch() {
        // No engine knows this session: nothing else would end its search.
        if (session != null) {
            session.abandon();
        }
    }

    private void session() {
        session = waker(wake(BOTH, List.of(), 10, 40, 20));
    }

    private void seek(boolean lost, Duration within) {
        sim.spawn("seek", () -> {
            Calls calls = new Calls(session);
            WakeGoal goal = new WakeGoal(ports.sonos(), (WakePlan) session.plan(), session.id().musicKey());
            found.set(new WakeSeek(session, calls, goal, lost ? NOW : null).until(calls.now().plus(within)));
        });
        sim.runNow();
    }

    private void seek() {
        session();
        seek(false, Duration.ofMinutes(10));
    }

    private void afterAPlay(String playback) {
        sonos.after = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                BOTH.forEach(room -> sonos.room(room).playback = playback);
            }
        };
    }

    private long plays() {
        return applied("play").size();
    }

    @Test
    void musicThatStartsIsFoundWithinSecondsAndNothingMoreIsSaid() {
        seek();
        seconds(5);

        assertThat(found).hasValue(true);
        assertThat(plays()).isEqualTo(1);
        minutes(3);
        assertThat(alerts).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void musicThatIsSlowToStartIsSaidToBeTriedAfterAMinute() {
        afterAPlay("STOPPED");
        seek();
        seconds(59);
        assertThat(alerts).isEmpty();
        seconds(2);

        assertThat(alerts).containsExactly("Wake-up still trying");
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOPPED", "TRANSITIONING"})
    void aSpeakerThatTakesEveryPlayAndNeverSoundsIsGivenUpAtTheDeadline(String playback) {
        afterAPlay(playback);
        session();
        seek(false, Duration.ofMinutes(3));
        seconds(175);
        long sent = plays();
        seconds(70);

        assertThat(found).hasValue(false);
        assertThat(alerts).endsWith("Wake-up failed");
        assertThat(plays()).isLessThanOrEqualTo(sent + 1);
        minutes(5);
        assertThat(plays()).isLessThanOrEqualTo(sent + 1);
    }

    @ParameterizedTest
    @CsvSource({"STOPPED, 19, 36", "TRANSITIONING, 59, 75"})
    void aPlayIsGivenItsTimeBeforeAnotherIsSent(String playback, long before, long after) {
        afterAPlay(playback);
        seek();
        seconds(before);
        assertThat(plays()).isEqualTo(1);
        seconds(after - before);

        assertThat(plays()).isEqualTo(2);
    }

    @Test
    void anotherFavouriteOnItsWayIsNotWaitedForAsOurs() {
        sonos.playing("radio_two", 10, "lounge", "bed1");
        BOTH.forEach(room -> sonos.room(room).playback = "TRANSITIONING");

        seek();
        seconds(5);

        assertThat(plays()).isEqualTo(1);
    }

    @Test
    void aSessionStoppedWhileItSeeksSendsNothingMore() {
        afterAPlay("STOPPED");
        seek();
        seconds(5);

        session.stop(java.util.Map.of());
        minutes(2);

        assertThat(found).hasValue(false);
        assertThat(plays()).isEqualTo(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSessionThatIsNoLongerToSaySoIsNotSaidToBeTrying() {
        afterAPlay("STOPPED");
        seek();
        seconds(5);

        session.quiet().stop();
        minutes(2);

        assertThat(alerts).doesNotContain("Wake-up still trying");
    }

    @Test
    void aShutdownEndsTheSearchAtOnce() {
        afterAPlay("STOPPED");
        seek();
        seconds(5);

        session.abandon();
        sim.runNow();

        assertThat(found).hasValue(false);
        assertThat(plays()).isEqualTo(1);
        assertThat(sim.alive()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"radio_two, 0", ", 1"})
    void afterALossSomethingElseThatStaysThirtySecondsIsLeftAlone(String favourite, int told) {
        sonos.playing(favourite, 10, "lounge", "bed1");
        session();
        seek(true, Duration.ofMinutes(10));
        seconds(29);
        assertThat(found).hasValue(null);
        seconds(3);

        assertThat(found).hasValue(false);
        assertThat(alerts).hasSize(told);
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aRoomWithOurMusicMeansTheOthersNoiseIsNotSomebodysChoice() {
        sonos.playing("radio_one", 10, "lounge");
        sonos.playing("radio_two", 10, "bed1");
        session();
        seek(true, Duration.ofMinutes(10));
        seconds(45);

        assertThat(found).hasValue(true);
    }

    @Test
    void afterALossAPersonsPauseEndsTheSearchAtOnce() {
        sonos.playing("radio_one", 10, "lounge", "bed1");
        seconds(1);
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        seconds(1);
        session();

        seek(true, Duration.ofMinutes(10));

        assertThat(found).hasValue(false);
        assertThat(sonos.sent).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPlayThatWasDoneIsTheWakeHoweverQuietAndAnUnsureOneIsNot(boolean quiet) {
        sonos.room("lounge").cap = null;
        if (quiet) {
            sonos.after = line -> {
                if (line.endsWith("/favourites/radio_one")) {
                    BOTH.forEach(room -> sonos.room(room).volume = 1);
                }
            };
        }

        seek();
        seconds(10);

        assertThat(found).hasValue(true);
        assertThat(plays()).isEqualTo(1);
    }

    @Test
    void aMutedRoomIsUnmutedBeforeThePlay() {
        sonos.room("bed1").muted = true;

        seek();
        seconds(10);

        assertThat(applied("unmute")).containsExactly("unmute bed1");
        assertThat(found).hasValue(true);
    }
}
