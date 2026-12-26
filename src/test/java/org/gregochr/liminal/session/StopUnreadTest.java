package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A Stop pressed again before the saved sessions have been read counts from its own time. */
class StopUnreadTest extends EngineFixture {

    @Test
    void aStopPressedAgainBeforeTheSessionsWereReadIsCarriedOutThoughTheFirstWasLongAgo() {
        SleepPlan plan = sleep(List.of("lounge"), List.of(LAMPS));
        SavedSession record = Records.of(SessionId.sleep(USER, NOW), plan, NOW, NOW.plusSeconds(600));
        record.setPlayed("lounge");
        record.setStoppedAt(NOW);
        record.setStopLights(true);
        // The first press's calls landed; liminal stopped before the session was saved as over.
        record.setLanded("sonos:lounge,hue:" + LAMPS);
        store.saved.put(record.getSessionKey(), record);
        sim.run(Duration.ofHours(2));
        sonos.playing("radio_one", 20, "lounge");
        seconds(5);

        engine.stopSleep(USER);
        engine.resume();
        seconds(30);

        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(hue.sent).isEmpty();
        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isEqualTo(NOW.plus(Duration.ofHours(2)).plusSeconds(5));
    }
}
