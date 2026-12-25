package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What becomes of each kind of saved session when it is taken up again. */
class AdoptTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private SavedSession sleeper() {
        SessionPlan plan = sleep(ONE, List.of());
        SavedSession record = Records.of(SessionId.sleep(USER, NOW), plan, NOW, NOW.plusSeconds(600));
        store.saved.put(record.getSessionKey(), record);
        return record;
    }

    private SavedSession waker() {
        WakePlan plan = wake(ONE, List.of(), 10, 40, 20);
        SavedSession record = Records.of(SessionId.wake(ALARM, NOW), plan, NOW, NOW.plusSeconds(600));
        store.saved.put(record.getSessionKey(), record);
        return record;
    }

    private void takeUpAfter(Duration away) {
        sim.run(away);
        engine.resume();
        seconds(1);
    }

    private Instant endOf(SavedSession record) {
        return store.get(record.getSessionKey()).getEndedAt();
    }

    @Test
    void anEngineShutDownTakesNothingUp() {
        sleeper();
        engine.shutdown();

        takeUpAfter(Duration.ofSeconds(1));

        assertThat(sonos.sent).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSessionThatHasNothingLeftIsEndedAndSentNothing() {
        SavedSession record = sleeper();
        record.setRooms("");

        takeUpAfter(Duration.ofMinutes(1));

        assertThat(endOf(record)).isEqualTo(NOW.plusSeconds(60));
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void anEndedSessionThatHasNothingLeftKeepsTheTimeItEnded() {
        SavedSession record = sleeper();
        record.setRooms("");
        record.setEndedAt(NOW.plusSeconds(10));

        takeUpAfter(Duration.ofMinutes(1));

        assertThat(endOf(record)).isEqualTo(NOW.plusSeconds(10));
    }

    @Test
    void anEndedSessionIsNotStartedAgain() {
        SavedSession record = sleeper();
        record.setEndedAt(NOW.plusSeconds(10));

        takeUpAfter(Duration.ofMinutes(1));
        minutes(5);

        assertThat(sonos.sent).isEmpty();
        assertThat(endOf(record)).isEqualTo(NOW.plusSeconds(10));
        assertThat(engine.sessions(USER)).isEmpty();
    }

    @Test
    void aStopSavedMoreThanAnHourAgoIsNotTriedAgain() {
        SavedSession record = sleeper();
        record.setStoppedAt(NOW);
        record.setPlayed("lounge");
        sonos.playing("radio_one", 20, "lounge");

        takeUpAfter(Duration.ofHours(1));
        minutes(2);

        assertThat(sonos.sent).isEmpty();
        assertThat(endOf(record)).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void aStopSavedWithinTheHourIsFinishedAndTheSessionEndsOnce() {
        SavedSession record = sleeper();
        record.setStoppedAt(NOW);
        record.setPlayed("lounge");
        sonos.playing("radio_one", 20, "lounge");

        takeUpAfter(Duration.ofMinutes(59));
        minutes(2);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(endOf(record)).isNotNull();
    }

    @Test
    void aStopOfASessionThatHadEndedLeavesItsEnd() {
        SavedSession record = sleeper();
        record.setStoppedAt(NOW.plusSeconds(20));
        record.setEndedAt(NOW.plusSeconds(10));
        record.setPlayed("lounge");

        takeUpAfter(Duration.ofMinutes(2));
        minutes(2);

        assertThat(endOf(record)).isEqualTo(NOW.plusSeconds(10));
    }

    @Test
    void aRoomLeftOverThatIsNoLongerTheSessionsIsNotWaitedFor() {
        SavedSession record = sleeper();
        record.setEndedAt(NOW.plusSeconds(10));
        record.setLeftOver("sonos:study=wake-7-1");
        sonos.playing("radio_one", 20, "study");

        takeUpAfter(Duration.ofMinutes(1));
        minutes(2);

        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aRoomLeftOverToASessionThatIsGoneIsPausedOnItsOwn() {
        SavedSession record = sleeper();
        record.setEndedAt(NOW.plusSeconds(10));
        record.setPlayed("lounge");
        record.setLeftOver("sonos:lounge=wake-7-1");
        sonos.playing("radio_one", 20, "lounge");

        takeUpAfter(Duration.ofMinutes(1));
        minutes(2);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @ParameterizedTest
    @CsvSource({"5399, 0", "5401, 1"})
    void aSleepOverAnHourPastItsEndIsOnlyTold(long away, int told) {
        sleeper();

        takeUpAfter(Duration.ofSeconds(away));
        seconds(1);

        assertThat(alerts.stream().filter("Sleep timer ended"::equals)).hasSize(told);
    }

    @ParameterizedTest
    @CsvSource({"599, 0", "600, 1"})
    void aWakeNeverStartedIsMissedOnceItsDeadlineIsPast(long away, int missed) {
        waker();

        takeUpAfter(Duration.ofSeconds(away));

        assertThat(alerts.stream().filter("Alarm missed"::equals)).hasSize(missed);
    }

    @ParameterizedTest
    @CsvSource({"true, false, 1799, 0", "true, false, 1800, 1", "false, true, 1799, 0", "false, true, 1800, 1"})
    void aWakeWhoseMusicIsOverOrBegunGoesByItsEnd(boolean begun, boolean settled, long away, int told) {
        SavedSession record = waker();
        if (begun) {
            record.setMusicStartedAt(NOW);
        }
        if (settled) {
            record.setOver("music");
        }

        takeUpAfter(Duration.ofSeconds(away));

        assertThat(alerts.stream().filter("Wake-up ended"::equals)).hasSize(told);
        assertThat(alerts).doesNotContain("Alarm missed");
    }

    @ParameterizedTest
    @CsvSource({"100, 600", "500, 680"})
    void aWakeTakenUpLateHasAtLeastThreeMinutesLeftButNoLessThanItHad(long away, long deadline) {
        SavedSession record = waker();

        takeUpAfter(Duration.ofSeconds(away));

        assertThat(store.get(record.getSessionKey()).getDeadline()).isEqualTo(NOW.plusSeconds(deadline));
    }
}
