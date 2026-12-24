package org.gregochr.liminal.service.sleep;

import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.SleepOrder;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Starts and stops a user's sleep. */
@Service
public class SleepService {

    private final SettingsService settings;
    private final Engine engine;

    /** Makes it. */
    public SleepService(SettingsService settings, Engine engine) {
        this.settings = settings;
        this.engine = engine;
    }

    /** Starts a sleep, unless one is running or something it needs has not been chosen. */
    public synchronized void start(long userId) {
        SettingsView chosen = settings.get(userId);
        if (engine.sessions(userId).stream()
                .anyMatch(session -> session.alarmId() == null && session.phase().live())) {
            throw new ConflictException("A sleep is already running.");
        }
        check(chosen);
        engine.startSleep(order(userId, chosen));
    }

    private static void check(SettingsView chosen) {
        if (!chosen.sonosEnabled() && !chosen.hueEnabled()) {
            throw new ConflictException("Neither Sonos nor the Hue lights are switched on in Settings.");
        }
        if (chosen.sonosEnabled() && (chosen.sonosRooms().isEmpty() || chosen.sleepFavourite() == null)) {
            throw new ConflictException("Choose a room and a sleep favourite in Settings.");
        }
        if (chosen.hueEnabled() && chosen.hueGroups().isEmpty()) {
            throw new ConflictException("Choose a Hue room or zone in Settings.");
        }
    }

    private static SleepOrder order(long userId, SettingsView chosen) {
        boolean music = chosen.sonosEnabled();
        return new SleepOrder(userId,
            music ? chosen.sonosRooms().stream().map(SettingsView.Room::key).toList() : List.of(),
            music ? chosen.sleepFavourite().key() : null,
            chosen.hueEnabled() ? chosen.hueGroups().stream().map(SettingsView.Group::resource).toList() : List.of(),
            chosen.sleepMinutes(), chosen.sleepCurve());
    }

    /** Stops the user's sleep. */
    public CompletableFuture<StopOutcome> stop(long userId) {
        return engine.stopSleep(userId);
    }
}
