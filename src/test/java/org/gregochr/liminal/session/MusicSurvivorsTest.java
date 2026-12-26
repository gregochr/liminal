package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** What is done with the music after a gap or among other rooms, where mutation testing found it not held. */
class MusicSurvivorsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> BED = List.of("bed1");

    /** A wake saved as ringing since its start, whose room is now quiet. */
    private SavedSession rung() {
        SavedSession record = Records.of(SessionId.wake(ALARM, NOW), wake(ONE, List.of(), 10, 40, 20), NOW,
            NOW.plusSeconds(600));
        record.setPlayed("lounge");
        record.setMusicStartedAt(NOW.plusSeconds(5));
        record.setEndsAt(NOW.plusSeconds(1205));
        store.saved.put(record.getSessionKey(), record);
        sonos.playing("radio_one", 20, "lounge");
        sonos.room("lounge").playback = "PAUSED";
        return record;
    }

    private void takeUpAt(Duration later) {
        sim.run(later);
        engine.resume();
    }

    @Test
    void aWakeThatLostItsMusicBeforeTheRestartStartsItAgain() {
        SavedSession record = rung();
        record.setLosses(1);
        record.setSoundedAt(NOW.plusSeconds(30));
        record.setLostAt(NOW.plusSeconds(60));

        takeUpAt(Duration.ofSeconds(90));
        seconds(60);

        assertThat(applied("play")).isNotEmpty();
        assertThat(alerts).doesNotContain("Wake-up music stopped");
    }

    @Test
    void aPersonsPauseBetweenTheMusicLastSoundingAndItsLossStillCounts() {
        SavedSession record = rung();
        record.setLosses(1);
        record.setSoundedAt(NOW.plusSeconds(30));
        record.setLostAt(NOW.plusSeconds(65));
        sim.run(Duration.ofSeconds(35));
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());

        takeUpAt(Duration.ofSeconds(55));
        seconds(60);

        assertThat(applied("play")).isEmpty();
    }

    @Test
    void aWakeThatHadNotYetBeenHeardToSoundCanStillBeLost() {
        rung();

        takeUpAt(Duration.ofSeconds(30));
        seconds(90);

        assertThat(alerts).contains("Wake-up music restarted").doesNotContain("Something went wrong");
    }

    @Test
    void aSleepKeepsThePlansFavouriteOverMusicThatCannotYetBeNamed() {
        sonos.playing("radio_one", 20, "lounge");
        sonos.favouritesFrom = NOW.plus(Duration.ofHours(1));
        seconds(10);

        startSleep(sleep(ONE, List.of()));
        seconds(30);

        assertThat(store.get("sleep-3-" + (EPOCH_SECOND + 10)).getFavourite()).isEqualTo("radio_one");
    }

    @Test
    void aSleepSavesWhatItFindsPlayingAsItsFavourite() {
        sonos.playing("radio_two", 20, "lounge");
        seconds(10);

        startSleep(sleep(ONE, List.of()));
        seconds(30);

        assertThat(store.get("sleep-3-" + (EPOCH_SECOND + 10)).getFavourite()).isEqualTo("radio_two");
    }

    @Test
    void anOfflineCoordinatorThatIsNotChosenIsLeftBehindByASleep() {
        sonos.group("lounge", "bed1");
        sonos.room("lounge").online = false;

        startSleep(sleep(BED, List.of()));
        seconds(30);

        assertThat(applied("play")).containsExactly("play bed1 [bed1]");
    }

    @Test
    void anOfflineCoordinatorThatIsNotChosenIsLeftBehindByAWake() {
        sonos.group("lounge", "bed1");
        sonos.room("lounge").online = false;

        startWake(wake(BED, List.of(), 10, 40, 20));
        seconds(30);

        assertThat(applied("play")).containsExactly("play bed1 [bed1] 10");
    }

    private void resumeSleeper(FakeApi.Fault fault) {
        SavedSession record = Records.of(SessionId.sleep(USER, NOW), sleep(ONE, List.of()), NOW,
            NOW.plusSeconds(600));
        store.saved.put(record.getSessionKey(), record);
        sonos.fail("/favourites/radio_one", fault, 1);
        engine.resume();
    }

    @Test
    void aResumedSleepWhosePlayFailsOutrightSaysSoAtOnce() {
        resumeSleeper(FakeApi.Fault.FULL);

        seconds(5);

        assertThat(news).anyMatch(entry -> entry.startsWith("failed "))
            .doesNotContain("failed it did not start playing");
    }

    @Test
    void aResumedSleepWithNothingQueuedGivesUpItsPlayAsANewOneDoes() {
        resumeSleeper(FakeApi.Fault.STALE);

        seconds(30);

        assertThat(news).contains("failed it did not start playing");
    }

    @Test
    void aWakeAnotherClientPausesAndPlaysAgainIsOver() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);
        String key = sonos.followed().resources().get(LOUNGE).ramp().commandId();
        assertThat(key).isNotNull();
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());
        seconds(8);
        sonos.playing("radio_one", sonos.room("lounge").volume, "lounge");
        int ramps = applied("ramp ").size();

        minutes(5);

        assertThat(applied("ramp ")).hasSize(ramps);
    }

    @Test
    void soundThatCannotBeNamedIsNotPlayedOver() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);
        int played = applied("play").size();
        sonos.favouritesFrom = sim.clock.instant().plus(Duration.ofHours(1));

        minutes(3);

        assertThat(applied("play")).hasSize(played);
        assertThat(alerts).isEmpty();
    }

    @Test
    void theEndOfAWakeGivesItsVolumeToARoomThatFellSilentUnexplained() {
        Session session = new Session(SessionId.wake(ALARM, NOW), wake(ONE, List.of(), 10, 40, 20),
            Records.of(SessionId.wake(ALARM, NOW), wake(ONE, List.of(), 10, 40, 20), NOW, NOW.plusSeconds(600)),
            new SessionContext(ports, (userId, title, body) -> alerts.add(title), null, store));
        session.note("sonos:lounge", note -> note.level(35));
        sonos.playing("radio_one", 35, "lounge");
        sonos.room("lounge").playback = "PAUSED";
        seconds(5);

        new EndActions(session, new Calls(session)).volume(ONE, 40);

        assertThat(applied("volume")).containsExactly("volume lounge 40");
        session.abandon();
    }

    @Test
    void aLightTakenWhileItsFadeIsAboutToBePostedIsNoFailureOfTheOlderSession() {
        Instant[] taken = {null};
        hue.before = line -> {
            if (line.equals("GET /v1/state") && taken[0] == null) {
                taken[0] = sim.clock.instant();
                startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
            }
        };

        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(2);

        assertThat(taken[0]).isNotNull();
        assertThat(alerts).doesNotContain("Something went wrong");
    }

    @Test
    void theLightsOfASleepThatCannotBeReadPastItsEndAreNotTrackedForEver() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(39);
        hue.down = true;

        minutes(40);

        assertThat(alerts).contains("Fade did not finish");
    }

    @Test
    void aWakeThatCannotBeReadPastItsEndIsNotTrackedForEver() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(15);
        sonos.down = true;
        sonos.stick();

        minutes(30);

        assertThat(alerts).contains("Fade did not finish");
    }

    @Test
    void aFadeTakenUpOnARoomThatIsNotTheFirstIsFollowedThere() {
        sonos.room("lounge").online = false;
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        minutes(3);
        engine.shutdown();
        sonos.room("lounge").online = true;
        engine = engine();

        engine.resume();
        minutes(3);

        assertThat(applied("ramp rooms/lounge")).isEmpty();
    }

    @Test
    void aSleepThatCannotBeReadPastItsEndIsNotTrackedForEver() {
        startSleep(sleep(ONE, List.of()));
        minutes(15);
        sonos.down = true;
        sonos.stick();

        minutes(55);

        assertThat(alerts).contains("Fade did not finish");
    }

    @Test
    void musicUnderAnOfflineCoordinatorIsNotTakenForPlayingAlready() {
        sonos.playing("radio_one", 20, "lounge", "bed1");
        sonos.room("lounge").online = false;
        seconds(10);

        startSleep(sleep(BED, List.of()));
        seconds(30);

        assertThat(applied("play")).containsExactly("play bed1 [bed1]");
    }

    @Test
    void aPlayThatGotNoAnswerIsStillGivenItsTimeBeforeAnother() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.NOTHING, 1);
        List<Instant> plays = new CopyOnWriteArrayList<>();
        sonos.before = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                plays.add(sim.clock.instant());
            }
        };

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(3);

        assertThat(plays).hasSizeGreaterThanOrEqualTo(2);
        assertThat(plays.get(1)).isAfterOrEqualTo(plays.get(0).plusSeconds(50));
    }

    @Test
    void quietMusicIsNoWakeThoughAPlayOfOursGotNoAnswer() {
        sonos.playing("radio_one", 5, "lounge");
        seconds(10);
        sonos.fail("/favourites/radio_one", FakeApi.Fault.NOTHING, 1);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);

        assertThat(applied("play")).isNotEmpty();
    }

    @Test
    void soundWithNoNameSaysNothingAfterALossWhileNoFavouritesAreListed() {
        SavedSession record = rung();
        record.setLosses(1);
        record.setSoundedAt(NOW.plusSeconds(30));
        record.setLostAt(NOW.plusSeconds(60));
        sonos.playing(null, 20, "lounge");
        sonos.favouritesFrom = NOW.plus(Duration.ofHours(1));

        takeUpAt(Duration.ofSeconds(90));
        minutes(2);

        assertThat(alerts).doesNotContain("Wake-up left alone");
    }

    @Test
    void aLightsFadeThatRanOutWhileLiminalWasAwayIsNotPostedAfresh() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(10);
        engine.shutdown();
        hue.restart();
        minutes(12);
        int posted = hue.sent.size();
        // As where the follower has heard from the service by the time the session is taken up.
        engine = null;
        engine = engine();

        engine.resume();
        minutes(3);

        assertThat(hue.sent.subList(posted, hue.sent.size())).noneMatch(line -> line.endsWith("/ramp"));
    }
}
