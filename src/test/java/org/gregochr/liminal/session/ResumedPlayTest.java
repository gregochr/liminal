package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** liminal restarts while a session's first play is still on its way through sonos-service. */
class ResumedPlayTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    /** A restart two seconds into a play that takes this long, so that what is sent again is answered 409 stale. */
    private void restartWhileThePlayIsOut(int seconds) {
        sonos.slow("/favourites/radio_one", seconds);
        startSleep(sleep(ONE, List.of()));
        seconds(2);
        engine.shutdown();
        engine = engine();
        engine.resume();
    }

    private List<String> ramps() {
        return sonos.done.stream().filter(entry -> entry.startsWith("ramp ")).toList();
    }

    @ParameterizedTest
    @ValueSource(ints = {15, 45, 80})
    void theMusicThatThenLandsIsFaded(int seconds) {
        restartWhileThePlayIsOut(seconds);

        minutes(3);

        assertThat(applied("play")).hasSize(1);
        assertThat(ramps()).hasSize(1);
        assertThat(news).noneMatch(entry -> entry.startsWith("failed"));
    }

    @Test
    void somebodyElsesMusicIsStillLeftAloneWhereOurPlayComesToNothing() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.FAILS, 1);
        restartWhileThePlayIsOut(15);
        sonos.playing("jazz_fm", 30, "lounge");

        minutes(3);

        assertThat(ramps()).isEmpty();
        assertThat(applied("pause")).isEmpty();
        assertThat(news).contains("failed it did not start playing");
    }

    @Test
    void aStopWhileTheMusicIsStillAwaitedEndsIt() {
        restartWhileThePlayIsOut(45);
        seconds(10);

        engine.stopSleep(USER);
        minutes(3);

        assertThat(ramps()).isEmpty();
        assertThat(sonos.room("lounge").playback).isNotEqualTo("PLAYING");
        assertThat(engine.sessions(USER)).isEmpty();
    }

    @Test
    void aWakesMusicThatThenLandsIsFaded() {
        sonos.slow("/favourites/radio_one", 45);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(2);
        engine.shutdown();
        engine = engine();
        engine.resume();

        minutes(3);

        assertThat(ramps()).hasSize(1);
        assertThat(alerts).doesNotContain("Wake-up failed");
    }
}
