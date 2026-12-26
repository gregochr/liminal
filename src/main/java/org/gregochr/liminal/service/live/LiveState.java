package org.gregochr.liminal.service.live;

import org.gregochr.liminal.service.engine.SessionPhase;

import java.time.Instant;
import java.util.List;

/**
 * The whole picture a browser is sent in a {@code state} event.
 *
 * @param sleep the sleep, or null
 * @param wakes at most one for each alarm
 * @param snoozes the snoozes waiting
 * @param banners what is wrong
 * @param alarms an opaque mark that changes whenever the stored alarms do, or null if they were never read
 */
public record LiveState(Sleep sleep, List<Wake> wakes, List<Snooze> snoozes, List<Banner> banners,
        String alarms) {

    /** A sleep session. */
    public record Sleep(SessionPhase phase, Integer volume, Integer targetVolume, Instant startAt, Instant endAt) {
    }

    /** A wake session. */
    public record Wake(long alarmId, SessionPhase phase, Integer volume, Integer targetVolume, Instant startAt,
            Instant endAt) {
    }

    /** A snooze waiting to ring. */
    public record Snooze(long alarmId, Instant restartAt) {
    }

    /** Something wrong; {@code name} is null where the kind names nothing. */
    public record Banner(BannerKind kind, String name) {
    }

    /** Copies the lists. */
    public LiveState {
        wakes = List.copyOf(wakes);
        snoozes = List.copyOf(snoozes);
        banners = List.copyOf(banners);
    }
}
