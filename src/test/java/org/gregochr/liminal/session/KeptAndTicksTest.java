package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Which levels are kept, and the clock that unknowns are settled by. */
class KeptAndTicksTest extends Bench {

    private static ResourceState room(boolean online, Integer volume) {
        return at(new Reported(online, false, "PLAYING", List.of("lounge"), "lounge", "radio_one", volume, false,
            false, null, null, null));
    }

    @Test
    void onlyARoomThatIsOnlineAndSaysItsVolumeHasItsLevelKept() {
        Map<String, ResourceState> heard = Map.of(Rooms.path("lounge"), room(true, 12),
            Rooms.path("bed1"), room(false, 13), Rooms.path("study"), room(true, null));
        Session session = sleeper();

        Kept.rooms(session, List.of("lounge", "bed1", "study", "attic"),
            path -> Optional.ofNullable(heard.get(path)));

        assertThat(session.note(SessionState.music("lounge"))).isEqualTo(Note.NONE.level(12));
        assertThat(session.note(SessionState.music("bed1"))).isEqualTo(Note.NONE);
        assertThat(session.note(SessionState.music("study"))).isEqualTo(Note.NONE);
        assertThat(session.note(SessionState.music("attic"))).isEqualTo(Note.NONE);
    }

    @Test
    void aLightThatIsOnWithoutSayingHowBrightCountsAsOff() {
        ResourceState dimless = at(new Reported(true, false, null, null, null, null, null, null, null, true, null,
            null));

        assertThat(Kept.level(Optional.of(dimless))).contains(Note.OFF);
    }

    /** The clock is private to the calls; nothing but the settling reads it, and that reads only the instant. */
    @Test
    void theClockUnknownsAreSettledByTellsTheMonotonicTimeAndHasNoOtherZone() throws Exception {
        SessionPorts counted = new SessionPorts(null, null, null, ports.clock(), () -> 1_500_000_000L, null,
            ports.spawner());
        Constructor<?> constructor = Class.forName(Calls.class.getName() + "$Ticks")
            .getDeclaredConstructor(SessionPorts.class);
        constructor.setAccessible(true);

        Clock ticks = (Clock) constructor.newInstance(counted);

        assertThat(ticks.instant()).isEqualTo(Instant.ofEpochSecond(1, 500_000_000));
        assertThat(ticks.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(ticks.withZone(ZoneId.of("Europe/London"))).isSameAs(ticks);
    }
}
